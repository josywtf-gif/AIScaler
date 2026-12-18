"""Retrieve only public QAIRT 2.49 SDK QNN headers via HTTP range requests."""
import io, pathlib, urllib.request, zipfile
VERSION="2.49.0.260730"
URL=f"https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/{VERSION}/v{VERSION}.zip"
class Remote(io.RawIOBase):
    def __init__(self):
        with urllib.request.urlopen(urllib.request.Request(URL,headers={"Range":"bytes=0-0"}),timeout=60) as r:
            if r.status!=206: raise RuntimeError("QAIRT server did not support Range")
            self.size=int(r.headers["Content-Range"].split("/")[-1]);self.url=r.geturl()
        self.pos=0;self.blocks={}
    def readable(self):return True
    def seekable(self):return True
    def tell(self):return self.pos
    def seek(self,offset,whence=0):
        self.pos=offset+(0 if whence==0 else self.pos if whence==1 else self.size);return self.pos
    def read(self,n=-1):
        end=self.size if n<0 else min(self.size,self.pos+n);parts=[]
        while self.pos<end:
            block=self.pos//1048576;off=self.pos%1048576
            if block not in self.blocks:
                lo=block*1048576;hi=min(self.size,lo+1048576)-1
                with urllib.request.urlopen(urllib.request.Request(self.url,headers={"Range":f"bytes={lo}-{hi}"}),timeout=120) as r:
                    data=r.read()
                    if r.status!=206 or len(data)!=hi-lo+1:raise IOError("Invalid SDK range")
                    self.blocks[block]=data
            part=self.blocks[block][off:off+end-self.pos];parts.append(part);self.pos+=len(part)
        return b"".join(parts)
root=pathlib.Path("app/src/main/cpp/qnn_headers")
with zipfile.ZipFile(Remote()) as z:
    anchor=next(n for n in z.namelist() if n.endswith("/include/QNN/QnnTypes.h"))
    prefix=anchor[:-len("QNN/QnnTypes.h")]
    for item in z.infolist():
        if item.is_dir() or not item.filename.startswith(prefix+"QNN/"):continue
        rel=pathlib.PurePosixPath(item.filename[len(prefix):])
        if ".." in rel.parts:raise RuntimeError("Invalid SDK path")
        out=root.joinpath(*rel.parts);out.parent.mkdir(parents=True,exist_ok=True);out.write_bytes(z.read(item))
assert (root/"QNN/QnnInterface.h").is_file()
