"""Test the system download path on the named isolated AVD without publishing a test release."""
import argparse
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
import re
import socket
import subprocess
import threading
import time

PAGE=bytes((i*29+7)&255 for i in range(65536))
SIZE=12*1024*1024


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path!="/pack":
            self.send_error(404)
            return
        offset=0
        requested=self.headers.get("Range")
        if requested:
            match=re.fullmatch(r"bytes=(\d+)-",requested)
            if not match or int(match[1])>=SIZE:
                self.send_error(416)
                return
            offset=int(match[1])
        self.send_response(206 if requested else 200)
        self.send_header("Accept-Ranges","bytes")
        self.send_header("ETag",'"blockcolc-qa-12m-1"')
        self.send_header("Content-Length",str(SIZE-offset))
        if requested:
            self.send_header("Content-Range",f"bytes {offset}-{SIZE-1}/{SIZE}")
        self.send_header("Content-Type","application/octet-stream")
        self.end_headers()
        try:
            while offset<SIZE:
                data=PAGE[offset%len(PAGE):]
                self.wfile.write(data)
                self.wfile.flush()
                offset+=len(data)
                time.sleep(.028)
        except (BrokenPipeError,ConnectionResetError,socket.timeout):
            pass

    def log_message(self,*args):
        pass


def run(a):
    def adb(*cmd,timeout=45):
        return subprocess.check_output([str(a.adb),"-s",a.serial,*cmd],text=True,
                                       encoding="utf8",errors="replace",timeout=timeout).strip()
    if not a.serial.startswith("emulator-") or adb("emu","avd","name").splitlines()[0]!=a.avd:
        raise ValueError("Use the dedicated QA emulator")
    remote="tcp:"+str(a.port)
    adb("install","--no-incremental","-r",str(a.probe))
    with ThreadingHTTPServer(("127.0.0.1",0),Fixture) as server:
        worker=threading.Thread(target=server.serve_forever,daemon=True)
        worker.start()
        captured=[]
        def capture_job():
            try:
                captured.append(adb("shell","dumpsys","jobscheduler","com.android.providers.downloads"))
            except (subprocess.SubprocessError,OSError) as error:
                captured.append(str(error))
        timer=threading.Timer(40,capture_job)
        bound=False
        try:
            adb("reverse","--no-rebind",remote,"tcp:"+str(server.server_port))
            bound=True
            timer.start()
            result=adb("shell","am","instrument","-w","-r","-e","port",str(a.port),
                       "com.blockcolc.iris.test/.DownloadProbe",timeout=205)
            a.report.write_text(result,"utf8")
            print(result)
            if "INSTRUMENTATION_CODE: -1" not in result or "retry, cancel, cleanup and checksum passed" not in result:
                log=adb("logcat","-d","-s","DownloadManager","DownloadThread","DownloadJobService","ConnectivityService")
                a.report.with_suffix(".log").write_text(log+"\n"+"\n".join(captured),"utf8")
                raise RuntimeError("Download test did not pass")
        finally:
            timer.cancel()
            if timer.is_alive(): timer.join()
            if bound: adb("reverse","--remove",remote)
            server.shutdown()
            worker.join()


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for field in ("adb","probe","report"):
        p.add_argument("--"+field,type=Path,required=True)
    p.add_argument("--serial",required=True)
    p.add_argument("--avd",required=True)
    p.add_argument("--port",type=int,default=39723)
    args=p.parse_args()
    if not 1024<=args.port<=65535: p.error("Choose an unprivileged fixture port")
    run(args)
