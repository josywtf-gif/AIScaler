"""Import MIT-licensed IFRNet-S from its immutable source revision ONCE.
Subsequent builds use only the AIScaler release. Verify upstream LFS digests
before publishing. App verifies the signed APK manifest before using a model.
"""
import hashlib, json, os, pathlib, subprocess, urllib.request, tempfile
TAG="models-ifrnet-s-v1"
REV="main" # Resolve once via API; freeze the exact model commit in the release manifest.
HF="AbrahamPJ/nightmare-ifrnet"
FILES=[f"ifrnet_s_832x480_g16_{a}.bin" for a in ("v75","v79")]
manifest=pathlib.Path("app/src/main/assets/models/ifrnet.properties")
manifest.parent.mkdir(parents=True,exist_ok=True)
def gh(*args,check=True):
    return subprocess.run(["gh",*args],check=check)
with tempfile.TemporaryDirectory() as td:
    dest=pathlib.Path(td)
    if gh("release","view",TAG,check=False).returncode==0:
        gh("release","download",TAG,"-p","ifrnet.properties","-D",td)
        for f in FILES:
            gh("release","download",TAG,"-p",f,"-D",td)
        props=dict(line.split("=",1) for line in (dest/"ifrnet.properties").read_text().splitlines() if "=" in line)
        for f in FILES:
            data=(dest/f).read_bytes()
            assert len(data)==int(props[f+".size"]) and hashlib.sha256(data).hexdigest()==props[f+".sha256"]
    else:
        api=f"https://huggingface.co/api/models/{HF}?blobs=true"
        with urllib.request.urlopen(api,timeout=60) as r: metadata=json.load(r)
        REV=metadata["sha"]
        assert len(REV)==40
        siblings={pathlib.PurePosixPath(x["rfilename"]).name:x for x in metadata["siblings"]}
        print("Source revision",REV,"available files",sorted(siblings),flush=True)
        props={"source.revision":REV}
        for f in FILES:
            lfs=siblings[f]["lfs"]; expected=lfs.get("sha256") or lfs["oid"]
            expected=expected.removeprefix("sha256:");size=int(lfs["size"])
            url=f"https://huggingface.co/{HF}/resolve/{REV}/{siblings[f]['rfilename']}"
            with urllib.request.urlopen(url,timeout=180) as r: data=r.read()
            assert len(data)==size and hashlib.sha256(data).hexdigest()==expected
            (dest/f).write_bytes(data);props[f+".size"]=str(size);props[f+".sha256"]=expected
        (dest/"ifrnet.properties").write_text("".join(f"{k}={v}\n" for k,v in sorted(props.items())))
        gh("release","create",TAG,*[str(dest/f) for f in FILES+["ifrnet.properties"]],"app/src/main/assets/third_party_licenses/ifrnet.txt","--target",os.environ["GITHUB_SHA"],"--latest=false","--title","IFRNet-S model pack v1","--notes","MIT model mirror. Original IFRNet-S GoPro weights, QNN FP16/g16 conversion by AbrahamPJ. Pinned upstream revision "+REV)
    manifest.write_bytes((dest/"ifrnet.properties").read_bytes())
    print("Verified IFRNet-S GitHub model pack",TAG)
