"""Build-time only: verified MIT RIFE weights, fixed NPU input shape, CPU smoke test."""
from pathlib import Path
import hashlib
import urllib.request
import onnx
from onnxsim import simplify
import onnxruntime as ort
import numpy as np

url = "https://huggingface.co/edgetools/rife/resolve/main/rife49.onnx"
sha = "76e4cef9ab42fa7dd4e8f6e4aba47462051e3faa969e4bca6479784fbab0ac6f"
dest = Path("app/src/main/assets/models/rife49_768x352.onnx")
dest.parent.mkdir(parents=True, exist_ok=True)
src = urllib.request.urlopen(url, timeout=120).read()
if hashlib.sha256(src).hexdigest() != sha:
    raise RuntimeError("RIFE checksum mismatch")
m = onnx.load_from_string(src)
shapes = {"img0": [1,3,352,768], "img1": [1,3,352,768], "timestep": [1]}
m, ok = simplify(m, overwrite_input_shapes=shapes)
if not ok:
    raise RuntimeError("RIFE simplification validation failed")
onnx.checker.check_model(m)
onnx.save(m, dest)
s = ort.InferenceSession(str(dest), providers=["CPUExecutionProvider"])
a = np.zeros((1,3,352,768), dtype=np.float32)
r = s.run(["output"], {"img0":a,"img1":a,"timestep":np.array([.5],dtype=np.float32)})[0]
assert r.shape == a.shape and np.isfinite(r).all()
print("RIFE fixed-shape model smoke test passed")
