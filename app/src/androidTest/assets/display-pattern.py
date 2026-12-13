import ctypes as c, os, time
x = c.CDLL('libX11.so.6')
P, U, I, L = c.c_void_p, c.c_ulong, c.c_int, c.c_long
def bind(name, result, args):
    f = getattr(x, name); f.restype = result; f.argtypes = args; return f
open_display=bind('XOpenDisplay',P,[c.c_char_p]); root_window=bind('XDefaultRootWindow',U,[P])
create=bind('XCreateSimpleWindow',U,[P,U,I,I,c.c_uint,c.c_uint,c.c_uint,U,U])
change=bind('XChangeWindowAttributes',I,[P,U,U,P]); map_window=bind('XMapRaised',I,[P,U])
geometry=bind('XGetGeometry',I,[P,U,c.POINTER(U),c.POINTER(I),c.POINTER(I),c.POINTER(c.c_uint),c.POINTER(c.c_uint),c.POINTER(c.c_uint),c.POINTER(c.c_uint)])
resize=bind('XResizeWindow',I,[P,U,c.c_uint,c.c_uint]); gc_new=bind('XCreateGC',P,[P,U,U,P])
foreground=bind('XSetForeground',I,[P,P,U]); fill=bind('XFillRectangle',I,[P,U,P,I,I,c.c_uint,c.c_uint])
flush=bind('XSync',I,[P,I]); pending=bind('XPending',I,[P]); next_event=bind('XNextEvent',I,[P,P])
class Attributes(c.Structure):
    _fields_=[('background_pixmap',U),('background_pixel',U),('border_pixmap',U),('border_pixel',U),('bit_gravity',I),('win_gravity',I),('backing_store',I),('backing_planes',U),('backing_pixel',U),('save_under',I),('event_mask',L),('do_not_propagate_mask',L),('override_redirect',I),('colormap',U),('cursor',U)]
d=open_display(None); assert d, 'X11 connection failed'
r=root_window(d); window=create(d,r,0,0,640,480,0,0,0)
a=Attributes(); a.override_redirect=1; a.event_mask=4
change(d,window,512|2048,c.byref(a)); map_window(d,window); gc=gc_new(d,window,0,None)
event=(L*24)(); size=None
try:
    deadline=time.monotonic()+120
    while time.monotonic()<deadline and not os.path.exists('/tmp/androix-pattern-stop'):
        root=U(); xx=I(); yy=I(); w=c.c_uint(); h=c.c_uint(); b=c.c_uint(); depth=c.c_uint()
        geometry(d,r,c.byref(root),c.byref(xx),c.byref(yy),c.byref(w),c.byref(h),c.byref(b),c.byref(depth))
        if size!=(w.value,h.value):
            size=(w.value,h.value); resize(d,window,*size)
            with open('/tmp/androix-pattern-size','w') as out: out.write(f'{size[0]}x{size[1]}')
        for column,row,color in [(0,0,0xff0000),(1,0,0x00ff00),(0,1,0x0000ff),(1,1,0xffff00)]:
            foreground(d,gc,color); fill(d,window,gc,column*(size[0]//2),row*(size[1]//2),size[0]//2+1,size[1]//2+1)
        flush(d,0)
        while pending(d):
            next_event(d,c.byref(event))
            if c.cast(c.byref(event),c.POINTER(I))[0]==4:
                with open('/tmp/androix-pattern-click','w') as out: out.write('click')
        time.sleep(.05)
finally:
    bind('XDestroyWindow',I,[P,U])(d,window)
    bind('XCloseDisplay',I,[P])(d)
