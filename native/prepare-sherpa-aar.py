"""Isolate Sherpa's native ONNX runtime from the app's Android ONNX runtime."""
import argparse
import hashlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("upstream", type=Path)
parser.add_argument("out", type=Path)
args = parser.parse_args()
expected = "67aa920e08c6fb6d784009ae8c58f8a151c59041bdf77fd90bbbe56eb9522975"
if hashlib.sha256(args.upstream.read_bytes()).hexdigest() != expected:
    raise SystemExit("Unexpected SHA-256 for the Sherpa ONNX 1.12.23 AAR")

original_soname = b"libonnxruntime.so\0"
isolated_soname = b"libsherpa-ortx.so\0"
assert len(original_soname) == len(isolated_soname)
with ZipFile(args.upstream) as original, ZipFile(args.out, "w", ZIP_DEFLATED) as result:
    for source in original.infolist():
        if source.filename.startswith(("jni/armeabi-v7a/", "jni/x86/")):
            continue
        name = source.filename
        value = original.read(source)
        if name.startswith("jni/") and name.endswith(".so"):
            name = name.replace("libonnxruntime.so", "libsherpa-ortx.so")
            value = value.replace(original_soname, isolated_soname)
        result.writestr(name, value)
