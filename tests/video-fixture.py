"""Deterministic subprocess producer. No network and no user content."""
import json,os,sys,time
url=sys.argv[-1]
if url.endswith('/restricted'):
    sys.stderr.write('ERROR: POCKET_NONPUBLIC_DESTINATION private-target\n');sys.exit(1)
if url.endswith('/bad-options'):
    sys.stderr.write('yt-dlp: error: no such option: --no-check-updates\n');sys.exit(2)
if url.endswith('/python-fail'):
    sys.stderr.write('Traceback (most recent call last):\n  File "/data/user/0/private/launcher.py", line 1\nModuleNotFoundError: No module named yt_dlp\n');sys.exit(1)
if url.endswith('/diagnostic'):
    sys.stderr.write('x'*200000+'\nERROR: transport https://cdn.example/audio?token=supersecret token=anothersecret /data/user/0/private/audio.m4a\n');sys.exit(7)
if url.endswith('/html'):
    for byte in b'\xef\xbb\xbf  <!DOCTYPE html><html><body>Site Unavailable</body></html>':sys.stdout.buffer.write(bytes([byte]));sys.stdout.flush()
    sys.exit()
if '--skip-download' in sys.argv:
    assert '--print' in sys.argv and '--dump-single-json' not in sys.argv
    projection = sys.argv[sys.argv.index('--print') + 1]
    assert 'title' in projection and 'formats' not in projection and 'playlist_index' in projection
    if url.endswith('/oversize'):
        print(json.dumps({'title': 'a' * (272 * 1024)}))
        sys.exit()
    if url.endswith('/multiple'):
        print('{}')
    if url.endswith('/broken'):
        print('private-metadata-url')
        sys.exit()
    sys.stderr.write('diagnostic\n'*20000);sys.stderr.flush()
    print(json.dumps({'title':'Видео · тест','duration':30,'_type':'video'}));sys.exit()
if '--pocket-metadata' in sys.argv:
    assert '--skip-download' not in sys.argv and '--output' in sys.argv
    identifier=url.split('=')[-1]
    meta=dict(title="Видео · тест", id=identifier, duration=31, extractor_key="Youtube", filesize=1024*1024+333)
    if identifier=='wrong-id123':meta['id']='aaaaaaaaaaa'
    if identifier=='wronglen123':meta['filesize']=2222
    if identifier=='live-test12':meta['is_live']=True
    header=json.dumps(meta,ensure_ascii=False).encode('utf-8')
    if identifier=='bad-json123':header=b'invalid'
    if identifier=='truncated12':sys.stdout.buffer.write(b'\0\0\0\x08abc');sys.exit()
    if identifier=='too-large12':sys.stdout.buffer.write((1024*1024).to_bytes(4,'big'));sys.exit()
    if identifier=='no-auth-123':sys.stderr.write("POCKET_YOUTUBE_UNAVAILABLE\n");sys.exit(1)
    sys.stdout.buffer.write(len(header).to_bytes(4,'big')+header)
if url.endswith('/fail'):
    sys.stderr.write('x'*200000+' ERROR HTTP Error 403: signed-private-url?token=secret\n');sys.stderr.flush();sys.stdout.buffer.write(b'x'*20000);sys.exit(1)
if url.endswith('/slow'):
    while True:sys.stdout.buffer.write(b's'*8192);sys.stdout.flush();time.sleep(.05)
size=1024*1024+333
for at in range(0,size,8192):sys.stdout.buffer.write(bytes(i%251 for i in range(at,min(size,at+8192))))
