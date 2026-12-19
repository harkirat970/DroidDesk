/* libva bridge to DroidDesk's Android hardware AVC encoder.
 * One synchronous encoder per display, with CPU-mappable NV12 surfaces.
 * Android generates the complete Annex B access unit, including SPS/PPS. */
#include <va/va_backend.h>
#include <va/va_enc_h264.h>
#include <arpa/inet.h>
#include <sys/time.h>
#include <unistd.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>

typedef VADriverContextP Context;
enum { LIMIT=256, CONFIG=1, ENCODER=1 };
typedef struct {
    void *ptr;
    VABufferType type;
    unsigned bytes, count, surface, mapped;
    VACodedBufferSegment segment;
    VAImage image;
} Buffer;
typedef struct {
    int fd, active, started, idr;
    unsigned maxw, maxh, coded, input, width, height, fps, bitrate;
    size_t allocated;
    Buffer buffers[LIMIT];
} State;
#define D ((State *)ctx->pDriverData)
#define CHECK(test,err) do { if (!(test)) return VA_STATUS_ERROR_##err; } while (0)
#define VALID(id) ((unsigned)(id)>0 && (unsigned)(id)<LIMIT && D->buffers[id].ptr)
#define SURFACE(id) (VALID(id) && D->buffers[id].surface)
#define OK VA_STATUS_SUCCESS
#define TRACE(msg,...) do { if (getenv("DROIDDESK_VA_TRACE")) fprintf(stderr,"dd-va: " msg "\n",##__VA_ARGS__); } while(0)

static int transfer(int fd, void *data, size_t len, int sending) {
    char *p=data;
    while (len) {
        ssize_t n=sending ? send(fd,p,len,MSG_NOSIGNAL) : recv(fd,p,len,0);
        if (n<0 && errno==EINTR) continue;
        if (n<=0) return 0;
        len-=n;
        p+=n;
    }
    return 1;
}
static int open_display(State *s) {
    FILE *f=fopen("/run/androix/media-session","re");
    if (!f) return 0;
    unsigned port;
    char token[37], msg[80];
    int fields=fscanf(f,"%u %36[0-9a-f-]",&port,token);
    fclose(f);
    if (fields!=2 || !port || port>65535 || strlen(token)!=36) return 0;
    s->fd=socket(AF_INET,SOCK_STREAM|SOCK_CLOEXEC,0);
    if (s->fd<0) return 0;
    struct timeval timeout={3,0};
    setsockopt(s->fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof timeout);
    setsockopt(s->fd,SOL_SOCKET,SO_SNDTIMEO,&timeout,sizeof timeout);
    struct sockaddr_in addr={.sin_family=AF_INET,.sin_port=htons(port),
                             .sin_addr.s_addr=htonl(INADDR_LOOPBACK)};
    if (connect(s->fd,(struct sockaddr *)&addr,sizeof addr)) return 0;
    int n=snprintf(msg,sizeof msg,"%s VAAPI\n",token);
    if (!transfer(s->fd,msg,n,1)) return 0;
    for (unsigned i=0;i<sizeof msg;i++) {
        if (!transfer(s->fd,msg+i,1,0)) break;
        if (msg[i]=='\n') {
            msg[i]=0;
            return sscanf(msg,"OK %u %u",&s->maxw,&s->maxh)==2 &&
                s->maxw<=1920 && s->maxh<=1080 && s->maxw>=128 && s->maxh>=128;
        }
    }
    return 0;
}
static VAStatus terminate(Context ctx) {
    for (int i=1;i<LIMIT;i++) free(D->buffers[i].ptr);
    if (D->fd>=0) close(D->fd);
    free(D);
    ctx->pDriverData=NULL;
    return OK;
}
static VAStatus profiles(Context ctx,VAProfile *list,int *n) {
    list[0]=VAProfileH264ConstrainedBaseline;
    *n=1;
    return OK;
}
static VAStatus entries(Context ctx,VAProfile profile,VAEntrypoint *list,int *n) {
    *n=0;
    CHECK(profile==VAProfileH264ConstrainedBaseline,UNSUPPORTED_PROFILE);
    list[0]=VAEntrypointEncSlice;
    *n=1;
    return OK;
}
static unsigned attribute(Context ctx,VAConfigAttribType type) {
    switch(type) {
        case VAConfigAttribRTFormat: return VA_RT_FORMAT_YUV420;
        case VAConfigAttribRateControl: return VA_RC_CBR|VA_RC_VBR;
        case VAConfigAttribEncMaxRefFrames: return 1;
        case VAConfigAttribEncMaxSlices: return 1;
        case VAConfigAttribEncPackedHeaders: return VA_ENC_PACKED_HEADER_NONE;
        case VAConfigAttribMaxPictureWidth: return D->maxw;
        case VAConfigAttribMaxPictureHeight: return D->maxh;
        default: return VA_ATTRIB_NOT_SUPPORTED;
    }
}
static VAStatus attributes(Context ctx,VAProfile profile,VAEntrypoint entry,VAConfigAttrib *a,int n) {
    CHECK(profile==VAProfileH264ConstrainedBaseline,UNSUPPORTED_PROFILE);
    CHECK(entry==VAEntrypointEncSlice,UNSUPPORTED_ENTRYPOINT);
    for(int i=0;i<n;i++) a[i].value=attribute(ctx,a[i].type);
    return OK;
}
static VAStatus create_config(Context ctx,VAProfile profile,VAEntrypoint entry,VAConfigAttrib *a,int n,VAConfigID *id) {
    VAStatus ret=attributes(ctx,profile,entry,NULL,0);
    if (ret!=OK) return ret;
    for (int i=0;i<n;i++) {
        TRACE("config %u = %u",a[i].type,a[i].value);
        unsigned mask=attribute(ctx,a[i].type);
        CHECK(mask!=VA_ATTRIB_NOT_SUPPORTED && !(a[i].value & ~mask),ATTR_NOT_SUPPORTED);
    }
    *id=CONFIG;
    return OK;
}
static VAStatus destroy_config(Context ctx,VAConfigID id) { CHECK(id==CONFIG,INVALID_CONFIG); return OK; }
static VAStatus query_config(Context ctx,VAConfigID id,VAProfile *profile,VAEntrypoint *entry,VAConfigAttrib *a,int *n) {
    CHECK(id==CONFIG,INVALID_CONFIG);
    *profile=VAProfileH264ConstrainedBaseline;
    *entry=VAEntrypointEncSlice;
    VAConfigAttribType types[]={VAConfigAttribRTFormat,VAConfigAttribRateControl,VAConfigAttribEncMaxRefFrames,
        VAConfigAttribEncMaxSlices,VAConfigAttribEncPackedHeaders,VAConfigAttribMaxPictureWidth,VAConfigAttribMaxPictureHeight};
    *n=sizeof types/sizeof types[0];
    for (int i=0;i<*n;i++) a[i].type=types[i];
    return attributes(ctx,*profile,*entry,a,*n);
}
static VAStatus surface_attributes(Context ctx,VAConfigID id,VASurfaceAttrib *attrs,unsigned *n) {
    CHECK(id==CONFIG,INVALID_CONFIG);
    if (!attrs) { *n=6; return OK; }
    CHECK(*n>=6,MAX_NUM_EXCEEDED);
    *n=6;
    int types[]={VASurfaceAttribPixelFormat,VASurfaceAttribMemoryType,VASurfaceAttribMinWidth,
                 VASurfaceAttribMinHeight,VASurfaceAttribMaxWidth,VASurfaceAttribMaxHeight};
    /* libavcodec allocates full macroblocks. 1080 visible rows use
       1088 rows of storage. Only visible pixels reach MediaCodec. */
    unsigned values[]={VA_FOURCC_NV12,VA_SURFACE_ATTRIB_MEM_TYPE_VA,128,128,D->maxw,(D->maxh+15)&~15u};
    for (int i=0;i<6;i++) {
        attrs[i].type=types[i];
        attrs[i].flags=VA_SURFACE_ATTRIB_GETTABLE|(i<2?VA_SURFACE_ATTRIB_SETTABLE:0);
        attrs[i].value.type=VAGenericValueTypeInteger;
        attrs[i].value.value.i=values[i];
    }
    return OK;
}

static VAStatus create_buffer(Context ctx,VAContextID context,VABufferType type,unsigned size,unsigned num,void *data,VABufferID *id) {
    CHECK(num && size && size<=16*1024*1024/num,INVALID_PARAMETER);
    size_t bytes=size*num;
    CHECK(D->allocated+bytes<=192*1024*1024,ALLOCATION_FAILED);
    for (unsigned i=1;i<LIMIT;i++) if (!D->buffers[i].ptr) {
        Buffer *b=D->buffers+i;
        b->ptr=calloc(1,bytes);
        CHECK(b->ptr,ALLOCATION_FAILED);
        b->type=type;
        b->bytes=bytes;
        b->count=num;
        D->allocated+=bytes;
        if (data) memcpy(b->ptr,data,bytes);
        *id=i;
        return OK;
    }
    return VA_STATUS_ERROR_ALLOCATION_FAILED;
}
static void release_buffer(Context ctx,unsigned id) {
    Buffer *b=D->buffers+id;
    D->allocated-=b->bytes;
    free(b->ptr);
    memset(b,0,sizeof *b);
}
static VAStatus destroy_buffer(Context ctx,VABufferID id) {
    CHECK(VALID(id) && !D->buffers[id].surface,INVALID_BUFFER);
    release_buffer(ctx,id);
    return OK;
}
static VAStatus set_elements(Context ctx,VABufferID id,unsigned num) {
    CHECK(VALID(id) && num && num<=D->buffers[id].count,INVALID_PARAMETER);
    return OK;
}
static VAStatus map_buffer(Context ctx,VABufferID id,void **ptr) {
    CHECK(VALID(id),INVALID_BUFFER);
    Buffer *b=D->buffers+id;
    *ptr=b->type==VAEncCodedBufferType?(void *)&b->segment:b->ptr;
    return OK;
}
static VAStatus unmap_buffer(Context ctx,VABufferID id) { CHECK(VALID(id),INVALID_BUFFER); return OK; }
static VAImageFormat nv12={.fourcc=VA_FOURCC_NV12,.byte_order=VA_LSB_FIRST,.bits_per_pixel=12};
static VAStatus formats(Context ctx,VAImageFormat *list,int *n) { list[0]=nv12; *n=1; return OK; }
static VAStatus image(Context ctx,VAImageFormat *format,int w,int h,VAImage *result) {
    CHECK(format && format->fourcc==VA_FOURCC_NV12,INVALID_IMAGE_FORMAT);
    CHECK(w>=2 && h>=2 && w<=2048 && h<=1152 && !(w&1) && !(h&1),RESOLUTION_NOT_SUPPORTED);
    VABufferID id;
    VAStatus ret=create_buffer(ctx,0,VAImageBufferType,w*h*3/2,1,NULL,&id);
    if (ret!=OK) return ret;
    *result=(VAImage){.image_id=id,.format=nv12,.buf=id,.width=w,.height=h,.data_size=w*h*3/2,
        .num_planes=2,.pitches={w,w},.offsets={0,w*h}};
    D->buffers[id].image=*result;
    return OK;
}
static VAStatus derive(Context ctx,VASurfaceID sid,VAImage *result) {
    CHECK(SURFACE(sid),INVALID_SURFACE);
    *result=D->buffers[sid].image;
    D->buffers[sid].mapped++;
    return OK;
}
static VAStatus destroy_image(Context ctx,VAImageID id) {
    CHECK(VALID(id) && D->buffers[id].type==VAImageBufferType,INVALID_IMAGE);
    if (!D->buffers[id].surface) return destroy_buffer(ctx,id);
    CHECK(D->buffers[id].mapped,INVALID_IMAGE);
    D->buffers[id].mapped--;
    return OK;
}
static VAStatus destroy_surfaces(Context ctx,VASurfaceID *ids,int n) {
    for (int i=0;i<n;i++) {
        CHECK(SURFACE(ids[i]),INVALID_SURFACE);
        CHECK(!D->buffers[ids[i]].mapped,SURFACE_BUSY);
        release_buffer(ctx,ids[i]);
    }
    return OK;
}
static VAStatus surfaces(Context ctx,int w,int h,int format,int n,VASurfaceID *ids) {
    CHECK(format==VA_RT_FORMAT_YUV420,UNSUPPORTED_RT_FORMAT);
    for (int i=0;i<n;i++) {
        VAImage im;
        VAStatus ret=image(ctx,&nv12,w,h,&im);
        if (ret!=OK) { destroy_surfaces(ctx,ids,i); return ret; }
        ids[i]=im.buf;
        D->buffers[im.buf].surface=1;
    }
    return OK;
}
static VAStatus surfaces2(Context ctx,unsigned format,unsigned w,unsigned h,VASurfaceID *ids,unsigned n,VASurfaceAttrib *attrs,unsigned count) {
    for (unsigned i=0;i<count;i++) {
        if (attrs[i].type==VASurfaceAttribMemoryType)
            CHECK(attrs[i].value.value.i==VA_SURFACE_ATTRIB_MEM_TYPE_VA,UNSUPPORTED_MEMORY_TYPE);
        if (attrs[i].type==VASurfaceAttribPixelFormat)
            CHECK(attrs[i].value.value.i==VA_FOURCC_NV12,UNSUPPORTED_RT_FORMAT);
        CHECK(attrs[i].type!=VASurfaceAttribExternalBufferDescriptor,UNSUPPORTED_MEMORY_TYPE);
    }
    return surfaces(ctx,w,h,format,n,ids);
}

static VAStatus create_context(Context ctx,VAConfigID id,int w,int h,int flags,VASurfaceID *surfs,int n,VAContextID *cid) {
    CHECK(id==CONFIG,INVALID_CONFIG);
    CHECK(!D->active,HW_BUSY);
    CHECK(w>=128 && h>=128 && w<=D->maxw && h<=((D->maxh+15)&~15u) && !((w|h)&1),RESOLUTION_NOT_SUPPORTED);
    D->width=w;
    D->height=(unsigned)h>D->maxh ? D->maxh : (unsigned)h;
    D->bitrate=4000000;
    D->fps=30;
    D->active=1;
    *cid=ENCODER;
    TRACE("context %dx%d",w,h);
    return OK;
}
static VAStatus destroy_context(Context ctx,VAContextID id) {
    CHECK(id==ENCODER && D->active,INVALID_CONTEXT);
    uint32_t stop=0;
    if (D->started) transfer(D->fd,&stop,4,1);
    D->active=D->started=D->input=D->coded=0;
    return OK;
}
static VAStatus begin(Context ctx,VAContextID id,VASurfaceID sid) {
    CHECK(id==ENCODER && D->active,INVALID_CONTEXT);
    CHECK(SURFACE(sid),INVALID_SURFACE);
    D->input=sid;
    D->coded=D->idr=0;
    return OK;
}
static VAStatus render(Context ctx,VAContextID id,VABufferID *ids,int n) {
    CHECK(id==ENCODER && D->active,INVALID_CONTEXT);
    for (int i=0;i<n;i++) {
        CHECK(VALID(ids[i]),INVALID_BUFFER);
        Buffer *b=D->buffers+ids[i];
        if (b->type==VAEncPictureParameterBufferType) {
            VAEncPictureParameterBufferH264 *p=b->ptr;
            CHECK(b->bytes>=sizeof *p,INVALID_BUFFER);
            D->coded=p->coded_buf;
            D->idr=p->pic_fields.bits.idr_pic_flag;
        } else if (b->type==VAEncSequenceParameterBufferType && !D->started) {
            VAEncSequenceParameterBufferH264 *seq=b->ptr;
            CHECK(b->bytes>=sizeof *seq,INVALID_BUFFER);
            if (seq->bits_per_second) D->bitrate=seq->bits_per_second;
            if (seq->frame_cropping_flag && seq->frame_crop_bottom_offset<8 &&
                D->height==16u*seq->picture_height_in_mbs)
                D->height-=seq->frame_crop_bottom_offset*2;
        } else if (b->type==VAEncMiscParameterBufferType) {
            VAEncMiscParameterBuffer *m=b->ptr;
            CHECK(b->bytes>=sizeof *m+4,INVALID_BUFFER);
            if (m->type==VAEncMiscParameterTypeRateControl && m->data[0]) D->bitrate=m->data[0];
            if (m->type==VAEncMiscParameterTypeFrameRate && !D->started) {
                unsigned den=m->data[0]>>16;
                unsigned fps=(m->data[0]&65535)/(den?den:1);
                if (fps>0 && fps<=60) D->fps=fps;
            }
        }
    }
    return OK;
}
static VAStatus end(Context ctx,VAContextID id) {
    CHECK(id==ENCODER && D->active,INVALID_CONTEXT);
    CHECK(SURFACE(D->input),INVALID_SURFACE);
    CHECK(VALID(D->coded) && D->buffers[D->coded].type==VAEncCodedBufferType,INVALID_BUFFER);
    Buffer *in=D->buffers+D->input, *out=D->buffers+D->coded;
    unsigned w=D->width,h=D->height,pitch=in->image.width;
    CHECK(w<=pitch && h<=in->image.height && h>=128,INVALID_SURFACE);
    if (D->bitrate<64000) D->bitrate=64000;
    if (D->bitrate>60000000) D->bitrate=60000000;
    if (!D->started) {
        uint32_t start[]={htonl(1),htonl(w),htonl(h),htonl(D->fps),htonl(D->bitrate)};
        CHECK(transfer(D->fd,start,sizeof start,1),OPERATION_FAILED);
        D->started=1;
    }
    uint32_t header[]={htonl(D->idr ? 3 : 2),htonl(D->bitrate)},length;
    CHECK(transfer(D->fd,header,sizeof header,1),OPERATION_FAILED);
    for (unsigned plane=0;plane<2;plane++) {
        uint8_t *base=(uint8_t *)in->ptr+in->image.offsets[plane];
        unsigned rows=plane?h/2:h;
        if (w==pitch) {
            CHECK(transfer(D->fd,base,w*rows,1),OPERATION_FAILED);
        } else for(unsigned r=0;r<rows;r++)
            CHECK(transfer(D->fd,base+pitch*r,w,1),OPERATION_FAILED);
    }
    CHECK(transfer(D->fd,&length,4,0),OPERATION_FAILED);
    length=ntohl(length);
    if (!length || length>out->bytes) {
        shutdown(D->fd,SHUT_RDWR);
        return VA_STATUS_ERROR_ENCODING_ERROR;
    }
    CHECK(transfer(D->fd,out->ptr,length,0),OPERATION_FAILED);
    out->segment=(VACodedBufferSegment){.buf=out->ptr,.size=length};
    TRACE("encoded %u bytes",length);
    return OK;
}
static VAStatus sync_surface(Context ctx,VASurfaceID id) { CHECK(SURFACE(id),INVALID_SURFACE); return OK; }
static VAStatus status(Context ctx,VASurfaceID id,VASurfaceStatus *s) { *s=VASurfaceReady; return sync_surface(ctx,id); }
static VAStatus palette(Context ctx,VAImageID id,unsigned char *p) { return VA_STATUS_ERROR_UNIMPLEMENTED; }
static VAStatus put_surface(Context ctx,VASurfaceID s,void *d,short a,short b,unsigned short c,unsigned short e,short f,short g,unsigned short h,unsigned short i,VARectangle *r,unsigned n,unsigned flags) { return VA_STATUS_ERROR_UNIMPLEMENTED; }
static VAStatus get_image(Context ctx,VASurfaceID s,int x,int y,unsigned w,unsigned h,VAImageID im) {
    CHECK(SURFACE(s) && VALID(im) && D->buffers[im].type==VAImageBufferType,INVALID_IMAGE);
    Buffer *src=D->buffers+s,*dest=D->buffers+im;
    CHECK(!x && !y && w==src->image.width && h==src->image.height &&
        dest->image.width==w && dest->image.height==h,UNIMPLEMENTED);
    memmove(dest->ptr,src->ptr,src->bytes);
    return OK;
}
static VAStatus put_image(Context ctx,VASurfaceID s,VAImageID im,int x,int y,unsigned w,unsigned h,int dx,int dy,unsigned dw,unsigned dh) {
    CHECK(SURFACE(s) && VALID(im) && D->buffers[im].type==VAImageBufferType,INVALID_IMAGE);
    Buffer *src=D->buffers+im,*dest=D->buffers+s;
    CHECK(!x && !y && !dx && !dy && w==dw && h==dh && w==src->image.width &&
        h==src->image.height && dest->image.width==w && dest->image.height==h,UNIMPLEMENTED);
    memmove(dest->ptr,src->ptr,src->bytes);
    return OK;
}
static VAStatus query_display(Context ctx,VADisplayAttribute *a,int *n) { *n=0; return OK; }
static VAStatus display_attr(Context ctx,VADisplayAttribute *a,int n) { return VA_STATUS_ERROR_ATTR_NOT_SUPPORTED; }
static VAStatus sub_formats(Context ctx,VAImageFormat *a,unsigned *flags,unsigned *n) { *n=0; return OK; }
static VAStatus create_sub(Context ctx,VAImageID id,VASubpictureID *sub) { return VA_STATUS_ERROR_UNIMPLEMENTED; }
static VAStatus destroy_sub(Context ctx,VASubpictureID id) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }
static VAStatus sub_image(Context ctx,VASubpictureID id,VAImageID im) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }
static VAStatus sub_key(Context ctx,VASubpictureID id,unsigned a,unsigned b,unsigned c) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }
static VAStatus sub_alpha(Context ctx,VASubpictureID id,float alpha) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }
static VAStatus sub_assoc(Context ctx,VASubpictureID id,VASurfaceID *s,int n,short x,short y,unsigned short w,unsigned short h,short a,short b,unsigned short c,unsigned short d,unsigned flags) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }
static VAStatus sub_remove(Context ctx,VASubpictureID id,VASurfaceID *s,int n) { return VA_STATUS_ERROR_INVALID_SUBPICTURE; }

#define DRIVER_INIT2(major,minor) __vaDriverInit_##major##_##minor
#define DRIVER_INIT(major,minor) DRIVER_INIT2(major,minor)
VAStatus DRIVER_INIT(VA_MAJOR_VERSION,VA_MINOR_VERSION)(Context ctx) {
    State *state=calloc(1,sizeof *state);
    CHECK(state,ALLOCATION_FAILED);
    state->fd=-1;
    ctx->pDriverData=state;
    if (!open_display(state)) {
        TRACE("encoder unavailable");
        terminate(ctx);
        return VA_STATUS_ERROR_OPERATION_FAILED;
    }
    TRACE("Android AVC ready");
    ctx->version_major=VA_MAJOR_VERSION;
    ctx->version_minor=VA_MINOR_VERSION;
    ctx->str_vendor="DroidDesk Android MediaCodec";
    ctx->max_profiles=ctx->max_entrypoints=ctx->max_image_formats=1;
    ctx->max_attributes=8;
    ctx->max_subpic_formats=ctx->max_display_attributes=1;
    *ctx->vtable=(struct VADriverVTable){
        .vaTerminate=terminate,.vaQueryConfigProfiles=profiles,.vaQueryConfigEntrypoints=entries,
        .vaGetConfigAttributes=attributes,.vaCreateConfig=create_config,.vaDestroyConfig=destroy_config,
        .vaQueryConfigAttributes=query_config,.vaQuerySurfaceAttributes=surface_attributes,
        .vaCreateSurfaces=surfaces,.vaCreateSurfaces2=surfaces2,.vaDestroySurfaces=destroy_surfaces,
        .vaCreateContext=create_context,.vaDestroyContext=destroy_context,
        .vaCreateBuffer=create_buffer,.vaDestroyBuffer=destroy_buffer,.vaBufferSetNumElements=set_elements,
        .vaMapBuffer=map_buffer,.vaUnmapBuffer=unmap_buffer,.vaBeginPicture=begin,
        .vaRenderPicture=render,.vaEndPicture=end,.vaSyncSurface=sync_surface,.vaQuerySurfaceStatus=status,
        .vaQueryImageFormats=formats,.vaCreateImage=image,.vaDeriveImage=derive,.vaDestroyImage=destroy_image,
        .vaSetImagePalette=palette,.vaPutSurface=put_surface,.vaGetImage=get_image,.vaPutImage=put_image,
        .vaQueryDisplayAttributes=query_display,.vaSetDisplayAttributes=display_attr,.vaGetDisplayAttributes=display_attr,
        .vaQuerySubpictureFormats=sub_formats,.vaCreateSubpicture=create_sub,.vaDestroySubpicture=destroy_sub,
        .vaSetSubpictureImage=sub_image,.vaSetSubpictureChromakey=sub_key,.vaSetSubpictureGlobalAlpha=sub_alpha,
        .vaAssociateSubpicture=sub_assoc,.vaDeassociateSubpicture=sub_remove
    };
    return OK;
}
