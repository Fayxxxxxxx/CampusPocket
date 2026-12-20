"""构建前在电脑上执行，校验后的英语模型及 ARM 运行库随 APK 分发。"""
from pathlib import Path
import hashlib, sys, urllib.request, zipfile
assets=Path('source/app/src/main/assets/zip-en')
cache=Path(sys.argv[1]) if len(sys.argv)>1 else Path('build/asr-cache')
model='https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-small-en-2023-06-26/resolve/e8add5377a6cb7b629b5a0e08d6afe7a73442814/'
release='https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.27/'
urls={'asr.jar':release+'sherpa-onnx-v1.12.27.jar','android.aar':release+'sherpa-onnx-static-link-onnxruntime-1.12.27.aar',
      'sherpa-LICENSE':'https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v1.12.27/LICENSE',
      'onnx-LICENSE':'https://raw.githubusercontent.com/microsoft/onnxruntime/main/LICENSE'}
checks={
    "asr.jar": "8751153fd21d0f382e7d0d209f5050879881b4de71681d3663d494c3c88fe0a2",
    "android.aar": "924e80072b6c72b1152abd3d938a4b262551b474f1fb0e42ba16b4ccb1bae261",
    "model/encoder-epoch-99-avg-1.int8.onnx": "3a6ac78a31cc2c60ca8c1e2e2f43c878fbbcaf051ada4900e0a42ef8ba53d375",
    "model/decoder-epoch-99-avg-1.onnx": "1621a13eaa7f6fc52380f025ee2a6a05b56a87754ab5a0f4f580a3928f3467a2",
    "model/joiner-epoch-99-avg-1.int8.onnx": "6b183b6ec656e4d3ca6b86d0aeca992dac14df80aae6b416d7c068d0ff2bd4d7",
    "model/tokens.txt": "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
    "sherpa-LICENSE": "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
    "onnx-LICENSE": "2f07c72751aed99790b8a4869cf2311df85a860b22ded05fa22803587a48922c"
}
def put(p,data):
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_bytes(data)
for key,digest in checks.items():
    path=cache/key
    if not path.exists():
        with urllib.request.urlopen(urls.get(key,model+path.name),timeout=120) as r:
            blob=r.read()
        if hashlib.sha256(blob).hexdigest()!=digest: raise ValueError(key)
        put(path,blob)
    if hashlib.sha256(path.read_bytes()).hexdigest()!=digest: raise ValueError(key)
    if key.startswith('model/') or key.endswith('LICENSE'):
        put(assets/path.name,path.read_bytes())
put(Path('source/app/libs/sherpa-onnx.jar'),(cache/'asr.jar').read_bytes())
with zipfile.ZipFile(cache/'android.aar') as aar:
    for abi in ['arm64-v8a','armeabi-v7a']:
        f=abi+'/libsherpa-onnx-jni.so'
        put(Path('source/app/src/main/jniLibs')/f,aar.read('jni/'+f))
print('PASS verified Android JNI, Java bindings and English model')
