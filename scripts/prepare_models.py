"""Pin public upstream revisions and verify exact bytes before bundling metadata.
Only small helper files are packaged in the APK. No user data."""
import json, hashlib, subprocess, pathlib, sys
from urllib.parse import quote
root = pathlib.Path("app/src/main/assets/models")
cache = pathlib.Path("model-cache")
root.mkdir(parents=True, exist_ok=True)
cache.mkdir(exist_ok=True)
def download(url, path):
    path = pathlib.Path(path)
    print("Downloading", url, flush=True)
    subprocess.run(["curl", "-fL", "--retry", "3", "--connect-timeout", "25", "--max-time", "600", "-o", str(path), url], check=True)
    return path
def sha(path):
    with open(path,"rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()
def api(repo):
    p=cache/(repo.replace("/","_")+".json")
    download("https://huggingface.co/api/models/"+repo+"?blobs=true",p)
    j=json.loads(p.read_text())
    return j["sha"], {v["rfilename"]:v for v in j["siblings"]}
def fetch(repo, revision, index, name, dest):
    url=f"https://huggingface.co/{repo}/resolve/{revision}/{quote(name,safe='/')}"
    p=download(url,dest)
    h=sha(p)
    row=index[name]
    lfs=row.get("lfs") or {}
    if lfs.get("sha256"): assert h==lfs["sha256"], name
    if row.get("size"): assert p.stat().st_size==row["size"], name
    return {"url":url+"?download=true","sha256":h,"bytes":p.stat().st_size}
def vocab(raw):
    if isinstance(raw,list): return raw
    for k in ("tokens","vocab","characters","labels"):
        if isinstance(raw.get(k),list): return raw[k]
    if "0" in raw: return [raw[str(i)] for i in range(len(raw))]
    return sorted(raw,key=raw.get)
ru_repo="protocolvoice/asr-models"
uz_repo="ali10x/ovoz-stt-v1-220m"
r, ri=api(ru_repo)
u, ui=api(uz_repo)
catalog={}
catalog["ru"]=fetch(ru_repo,r,ri,"gigaam_v3_e2e_ctc_int8.onnx",cache/"ru.onnx")
assert catalog["ru"]["sha256"]=="0aacb41f70f0f5aaac4b45dd430337b9e16b180f22c72af04db8516e7609c3c0"
catalog["speaker"]=fetch(ru_repo,r,ri,"speaker_embedding_camplus.onnx",cache/"speaker.onnx")
assert catalog["speaker"]["sha256"]=="f682b514c05d947ee3fa91cd6ec6c5c7543479a128373fa29b1faedccd21fd11"
catalog["uz"]=fetch(uz_repo,u,ui,"onnx/ctc.int8.onnx",cache/"uz.onnx")
fetch(uz_repo,u,ui,"onnx/features.onnx",root/"uz-features.onnx")
fetch(uz_repo,u,ui,"onnx/tokens.json",root/"uz-tokens.json")
v=vocab(json.loads((root/"uz-tokens.json").read_text()))
assert len(v)==59 and all(isinstance(t,str) for t in v),v
(root/"uz-tokens.json").write_text(json.dumps(v,ensure_ascii=False),encoding="utf8")
pv="3e0b436a37da32265a0ae6b0f315c76ad793ab07"
seg=download(f"https://raw.githubusercontent.com/conwerter1/protocolvoice/{pv}/app/src/main/assets/asr/segmentation.onnx",root/"segmentation.onnx")
if seg.stat().st_size<10000:
    seg=download(f"https://media.githubusercontent.com/media/conwerter1/protocolvoice/{pv}/app/src/main/assets/asr/segmentation.onnx",root/"segmentation.onnx")
assert seg.stat().st_size>10000
for name in ["LICENSE","LICENSE-GigaAM"]:
    if name in ui: fetch(uz_repo,u,ui,name,root/("Ovoz-"+name+".txt"))
catalog["provenance"]={"ru_revision":r,"uz_revision":u,"protocolvoice_commit":pv,"segmentation_sha256":sha(seg),"ru_tokens_sha256":sha(root/"ru-tokens.txt"),"uz_features_sha256":sha(root/"uz-features.onnx"),"uz_tokens_sha256":sha(root/"uz-tokens.json")}
(root/"catalog.json").write_text(json.dumps(catalog,ensure_ascii=False,indent=2),encoding="utf8")
print(json.dumps(catalog,indent=2),flush=True)
