3394c\
    /* Modified by DroidDesk for Taro. Profile 0 starts with marker 10, */\
    /* profile 00, show_existing_frame, frame_type, show_frame, error_resilient. */\
    /* Hidden references are decoded by VIDC but produce no CAPTURE frame. */\
    /* Keep their input sequence numbers, never wait for them on reuse. */\
    const int hidden_vp9 = c->codec == DMD_CODEC_VP9 && unit_len > 0 &&\
                            (unit[0] & 0xfa) == 0x80;\
    const int queued = !av1_no_output && !hidden_vp9;\
    if (queued)
3412s/c->pending_count--;/if (queued) c->pending_count--;/
3433s/if (c->pending_count/if (queued \&\& c->pending_count/
3459s/if (c->pending_count/if (queued \&\& c->pending_count/
3620s/c->pending_count--;/if (queued) c->pending_count--;/
3808s/if (c->pending_count/if (queued \&\& c->pending_count/
3819i\
    if (hidden_vp9) {\
        struct dmd_surface *ref = dmd_find_surface_locked(drv, target);\
        if (ref) {\
            ref->state = DMD_SURFACE_READY;\
            ref->decode_status = VA_STATUS_SUCCESS;\
        }\
    }
