"""Verify Ovoz on real Uzbek speech from FLEURS (CC BY 4.0)."""
import pathlib, json, subprocess, time, re, io, sys
subprocess.run([sys.executable,'-m','pip','install','--disable-pip-version-check','soundfile'],check=True)
import soundfile as sf
import numpy as np
import pyarrow.parquet as pq
import onnxruntime as ort
assets=pathlib.Path("app/src/main/assets/models")
cache=pathlib.Path("model-cache")
root="https://huggingface.co/datasets/google/fleurs/resolve/"
candidates=[root+"main/parquet-data/uz_uz/test-00000-of-00001.parquet",
            root+"e0b1862d94adaedc5d9b79bf63b078f85ce39e5e/uz_uz/test-00000-of-00001.parquet"]
try:
    listing=json.loads(subprocess.check_output(["curl","-fsSL","--max-time","30","https://huggingface.co/api/datasets/google/fleurs/tree/main/parquet-data/uz_uz?recursive=true"]))
    paths=[x["path"] for x in listing if x["type"]=="file" and "test" in x["path"] and x["path"].endswith(".parquet")]
    candidates=[root+"main/"+p for p in paths]+candidates
except Exception as e: print("Dataset tree lookup:",e,flush=True)
for url in candidates:
    print("Trying",url,flush=True)
    if subprocess.run(["curl","-fL","--retry","2","--max-time","200","-o","uz-test.parquet",url]).returncode==0:break
else: raise RuntimeError("Could not fetch FLEURS test shard")
table=pq.ParquetFile("uz-test.parquet")
print("Dataset schema:",table.schema_arrow,flush=True)
options=ort.SessionOptions()
options.intra_op_num_threads=4; options.inter_op_num_threads=1
front=ort.InferenceSession(str(assets/"uz-features.onnx"),sess_options=options,providers=["CPUExecutionProvider"])
model=ort.InferenceSession(str(cache/"uz.onnx"),sess_options=options,providers=["CPUExecutionProvider"])
v=json.loads((assets/"uz-tokens.json").read_text())
def normalize(s):
    return re.sub(r"[^\w\s']", "", s.lower().replace("ʻ","'").replace("’","'").replace("‘","'")).split()
def distance(a,b):
    d=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        new=[i]
        for j,y in enumerate(b,1):
            new.append(min(new[-1]+1,d[j]+1,d[j-1]+(x!=y)))
        d=new
    return d[-1]
success=0; tested=0; errors=0; words=0
for batch in table.iter_batches(batch_size=4,columns=["audio","transcription"]):
    for row in batch.to_pylist():
        audio=row["audio"]["bytes"]
        if not audio:continue
        uz,sr=sf.read(io.BytesIO(audio),dtype="float32",always_2d=True)
        uz=uz.mean(axis=1)
        if sr!=16000: uz=np.interp(np.arange(int(len(uz)*16000/sr))*sr/16000,np.arange(len(uz)),uz).astype(np.float32)
        if len(uz)<16000 or len(uz)>20*16000:continue
        t=time.monotonic()
        features,lengths=front.run(["features","length"],{"audio":uz[None,:]})
        logits,length=model.run(["log_probs","encoded_lengths"],{"features":features,"feature_lengths":lengths})
        ids=logits[0,:int(length[0])].argmax(axis=-1)
        result="".join(v[int(i)] for n,i in enumerate(ids) if i!=59 and (n==0 or i!=ids[n-1])).strip()
        ref=row["transcription"]
        a,b=normalize(ref),normalize(result)
        w=distance(a,b)
        errors+=w; words+=len(a); tested+=1
        success+=int(bool(b) and w<len(a))
        print(f"Sample {tested}: {len(uz)/16000:.1f}s, {time.monotonic()-t:.2f}s CPU; words={len(a)} errors={w}; recognized={result!r}",flush=True)
        if tested==5: break
    if tested==5: break
assert tested==5
print(f"REAL UZ: {success}/{tested} usable samples, aggregate WER = {errors/words:.1%}; small functional test only",flush=True)
assert success>=4 and errors/words<0.65, "Real speech validation failed"
