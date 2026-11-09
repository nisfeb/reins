# reins file dialog through the desktop portal (org.freedesktop.portal.FileChooser).
# argv: open|save TITLE START [EXT...]   (START: a directory for open, a path for save)
# prints the picked paths, one a line; exit 0 picked, 1 cancelled, 3 no portal here.
import sys, os, urllib.parse
try:
    import gi
    gi.require_version('Gio', '2.0')
    from gi.repository import Gio, GLib
except Exception:
    sys.exit(3)
mode, title, start, exts = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
try:
    bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    owner = bus.call_sync('org.freedesktop.DBus', '/org/freedesktop/DBus', 'org.freedesktop.DBus', 'NameHasOwner',
                          GLib.Variant('(s)', ('org.freedesktop.portal.Desktop',)), None, Gio.DBusCallFlags.NONE, 3000, None)
    if not owner.unpack()[0]: sys.exit(3)
except SystemExit: raise
except Exception: sys.exit(3)
token = 'reins%d' % os.getpid()
sender = bus.get_unique_name()[1:].replace('.', '_')
handle = '/org/freedesktop/portal/desktop/request/%s/%s' % (sender, token)
loop = GLib.MainLoop()
result = {'code': 1, 'uris': []}
def on_response(conn, snd, path, iface, sig, params):
    code, res = params.unpack()
    result['code'] = 0 if code == 0 else 1
    result['uris'] = res.get('uris', [])
    loop.quit()
bus.signal_subscribe('org.freedesktop.portal.Desktop', 'org.freedesktop.portal.Request', 'Response', handle, None,
                     Gio.DBusSignalFlags.NONE, on_response)
opts = {'handle_token': GLib.Variant('s', token)}
if mode == 'open':
    opts['multiple'] = GLib.Variant('b', True)
    if exts:
        globs = [(0, '*.' + e) for e in exts] + [(0, '*.' + e.upper()) for e in exts]
        opts['filters'] = GLib.Variant('a(sa(us))', [('Images', globs)])
    if os.path.isdir(start): opts['current_folder'] = GLib.Variant('ay', os.fsencode(start) + b'\0')
    method = 'OpenFile'
else:
    d, name = os.path.split(start)
    opts['current_name'] = GLib.Variant('s', name)
    if os.path.isdir(d): opts['current_folder'] = GLib.Variant('ay', os.fsencode(d) + b'\0')
    method = 'SaveFile'
try:
    bus.call_sync('org.freedesktop.portal.Desktop', '/org/freedesktop/portal/desktop', 'org.freedesktop.portal.FileChooser', method,
                  GLib.Variant('(ssa{sv})', ('', title, opts)), None, Gio.DBusCallFlags.NONE, 10000, None)
except Exception:
    sys.exit(3)
loop.run()
for u in result['uris']:
    p = urllib.parse.urlparse(u)
    if p.scheme == 'file': print(urllib.parse.unquote(p.path))
sys.exit(result['code'])
