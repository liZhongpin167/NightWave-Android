"""Loopback-only synthetic WebDAV, SMB2 and SFTP test fixtures (never a user's NAS).

Install paramiko and impacket in a separate test environment. Run with --root pointing
to a disposable fixture directory. Credentials are deliberately public test values.
"""
from pathlib import Path
import argparse
import io
import socket
import stat
import threading
import time
import urllib.parse
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import paramiko
from impacket.smbserver import SimpleSMBServer
from impacket.ntlm import compute_lmhash, compute_nthash

parser = argparse.ArgumentParser()
parser.add_argument('--root', required=True, type=Path)
options = parser.parse_args()
root = options.root.resolve()
root.mkdir(parents=True, exist_ok=True)
song = root / '测试.wav'
with wave.open(str(song), 'wb') as output:
    output.setnchannels(1); output.setsampwidth(2); output.setframerate(22050)
    import math, struct
    output.writeframes(b''.join(struct.pack('<h', int(math.sin(i * 2 * math.pi * 440 / 22050) * 1200)) for i in range(22050 * 8)))
(root / '测试.lrc').write_text('[00:00.00]合成测试音乐\n[00:04.00]Test fixture, no private music', encoding='utf-8')

class DAV(BaseHTTPRequestHandler):
    def log_message(self, *_): pass
    def do_PROPFIND(self):
        rows = ['<d:response><d:href>/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>']
        for path in root.iterdir():
            rows.append(f'<d:response><d:href>/{urllib.parse.quote(path.name)}</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>{path.stat().st_size}</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>')
        data = ('<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">' + ''.join(rows) + '</d:multistatus>').encode()
        self.send_response(207); self.send_header('Content-Length',str(len(data))); self.end_headers(); self.wfile.write(data)
    def do_GET(self): self.file(False)
    def do_HEAD(self): self.file(True)
    def file(self, head):
        path = root / urllib.parse.unquote(self.path.split('?')[0]).lstrip('/')
        if path.parent != root or not path.is_file(): self.send_error(404); return
        data=path.read_bytes(); start=0
        if self.headers.get('Range'): start=int(self.headers['Range'].split('=')[1].split('-')[0])
        if start >= len(data): self.send_error(416); return
        self.send_response(206 if self.headers.get('Range') else 200)
        self.send_header('Content-Length',str(len(data)-start)); self.send_header('ETag','"synthetic-v1"')
        if self.headers.get('Range'): self.send_header('Content-Range',f'bytes {start}-{len(data)-1}/{len(data)}')
        self.end_headers()
        if not head: self.wfile.write(data[start:])

class SSHAuth(paramiko.ServerInterface):
    def check_auth_password(self, username, password):
        return paramiko.AUTH_SUCCESSFUL if (username,password)==('fixture','fixture-password') else paramiko.AUTH_FAILED
    def get_allowed_auths(self, username): return 'password'
    def check_channel_request(self, kind, chanid): return paramiko.OPEN_SUCCEEDED if kind=='session' else paramiko.OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED

class SFTP(paramiko.SFTPServerInterface):
    def local(self,path):
        target=(root/path.lstrip('/')).resolve()
        return target if target==root or root in target.parents else None
    def list_folder(self,path):
        target=self.local(path)
        if target is None:return paramiko.SFTP_PERMISSION_DENIED
        result=[]
        for item in target.iterdir():
            entry=paramiko.SFTPAttributes.from_stat(item.stat());entry.filename=item.name;result.append(entry)
        return result
    def stat(self,path):
        target=self.local(path)
        return paramiko.SFTPAttributes.from_stat(target.stat()) if target and target.exists() else paramiko.SFTP_NO_SUCH_FILE
    lstat=stat
    def open(self,path,flags,attr):
        target=self.local(path)
        if not target or not target.is_file():return paramiko.SFTP_NO_SUCH_FILE
        handle=paramiko.SFTPHandle(flags);handle.readfile=target.open('rb');return handle

host_key=paramiko.RSAKey.generate(2048)
def serve_ssh():
    server=socket.socket();server.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1);server.bind(('127.0.0.1',12222));server.listen()
    def client(connection):
        transport=paramiko.Transport(connection);transport.add_server_key(host_key)
        transport.set_subsystem_handler('sftp',paramiko.SFTPServer,SFTP)
        try:
            transport.start_server(server=SSHAuth())
            while transport.is_active():time.sleep(.1)
        finally:transport.close()
    while True:
        connection,_=server.accept();threading.Thread(target=client,args=(connection,),daemon=True).start()

smb=SimpleSMBServer(listenAddress='127.0.0.1',listenPort=1445)
smb.addShare('Music',str(root),'Synthetic fixtures only',readOnly='yes')
smb.setSMB2Support(True)
smb.addCredential('fixture',0,compute_lmhash('fixture-password').hex(),compute_nthash('fixture-password').hex())
threading.Thread(target=smb.start,daemon=True).start()
threading.Thread(target=serve_ssh,daemon=True).start()
print('Synthetic fixtures: DAV 18981, SMB 1445, SFTP 12222; loopback only',flush=True)
ThreadingHTTPServer(('127.0.0.1',18981),DAV).serve_forever()
