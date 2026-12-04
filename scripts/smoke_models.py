"""Host CPU smoke test using synthetic speech, not an accuracy benchmark."""
import json, pathlib, time, subprocess, wave
import numpy as np
import onnxruntime as ort
import sherpa_onnx
assets=pathlib.Path("app/src/main/assets/models")
cache=pathlib.Path("model-cache")
def synth(text,voice):
    subprocess.run(["espeak-ng","-v",voice,"-s","125","-w","smoke.wav",text],check=True)
    with wave.open("smoke.wav","rb") as w:
        x=np.frombuffer(w.readframes(w.getnframes()),dtype="<i2").astype(np.float32)/32768
        sr=w.getframerate()
    return np.interp(np.arange(int(len(x)*16000/sr))*sr/16000,np.arange(len(x)),x).astype(np.float32)
start=time.monotonic()
rec=sherpa_onnx.OfflineRecognizer.from_nemo_ctc(model=str(cache/"ru.onnx"),tokens=str(assets/"ru-tokens.txt"),num_threads=4,feature_dim=64)
ru=synth("Сегодня мы обсуждаем цифровые технологии и развитие образования.","ru")
stream=rec.create_stream()
stream.accept_waveform(16000,ru)
rec.decode_stream(stream)
result=stream.result.text.strip()
assert result, "Russian decoder returned empty text"
print("RU smoke:",repr(result),"elapsed",time.monotonic()-start,flush=True)
del stream,rec
options=ort.SessionOptions()
options.intra_op_num_threads=4
options.inter_op_num_threads=1
front=ort.InferenceSession(str(assets/"uz-features.onnx"),sess_options=options,providers=["CPUExecutionProvider"])
model=ort.InferenceSession(str(cache/"uz.onnx"),sess_options=options,providers=["CPUExecutionProvider"])
voices=subprocess.check_output(["espeak-ng","--voices"],text=True)
voice="uz" if any(line.split()[1]=="uz" for line in voices.splitlines()[1:] if len(line.split())>1) else "tr"
uz=synth("Bugun biz raqamli texnologiyalar va ta'limni rivojlantirish haqida gaplashamiz.",voice)
f,l=front.run(["features","length"],{"audio":uz[None,:]})
assert l.dtype==np.int64 and f.shape[1]==64, (l.dtype,f.shape)
logits,length=model.run(["log_probs","encoded_lengths"],{"features":f,"feature_lengths":l})
v=json.loads((assets/"uz-tokens.json").read_text())
assert logits.shape[-1]==60
ids=logits[0,:int(length[0])].argmax(axis=-1)
result="".join(v[int(i)] for n,i in enumerate(ids) if i!=59 and (n==0 or i!=ids[n-1])).strip()
assert result, "Uzbek decoder returned empty text"
print("UZ smoke:",repr(result),"synthesis voice",voice,"elapsed",time.monotonic()-start,flush=True)
