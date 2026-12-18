"""Package the immutable IFRNet-S weights from AIScaler's own GitHub release only."""
import hashlib, pathlib, subprocess, tempfile, zipfile, sys

REPO = "josywtf-gif/AIScaler"
TAG = "models-ifrnet-s-v1"
REV = "97350cb90eb9c2d4e2813722856a1322ff4b810a"
FILES = {
    "ifrnet_s_832x480_g16_v75.bin": [
        13912408,
        "661dd8f084f4acf022e758e46b5f0ae0614efe717530463e134c4ac65c7e40f1"
    ],
    "ifrnet_s_832x480_g16_v79.bin": [
        14285176,
        "84699b4a35c9ce552a80e009f3b1a075a4e106b7cc8f4cabe78fde5ebf6a9254"
    ]
}
ROOT = pathlib.Path("app/src/main/assets/models")
def verify(name, data):
    size, sha = FILES[name]
    if len(data) != size or hashlib.sha256(data).hexdigest() != sha:
        raise RuntimeError("Pinned model verification failed: " + name)
def manifest():
    lines = ["source.revision=" + REV]
    for name, (size, sha) in sorted(FILES.items()):
        lines += [name + ".size=" + str(size), name + ".sha256=" + sha]
    return ("\n".join(lines)+"\n").encode()
if len(sys.argv) == 3 and sys.argv[1] == "--verify-apk":
    with zipfile.ZipFile(sys.argv[2]) as apk:
        for name in FILES:
            verify(name, apk.read("assets/models/"+name))
        if apk.read("assets/models/ifrnet.properties") != manifest():
            raise RuntimeError("APK model manifest mismatch")
    print("Both pinned IFRNet-S models are inside the APK")
else:
    ROOT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        for name in FILES:
            subprocess.run(["gh","release","download",TAG,"-R",REPO,"-p",name,"-D",td],check=True)
            data = (pathlib.Path(td)/name).read_bytes()
            verify(name, data)
            (ROOT/name).write_bytes(data)
        (ROOT/"ifrnet.properties").write_bytes(manifest())
    print("Embedded models verified from AIScaler GitHub; no external model source")
