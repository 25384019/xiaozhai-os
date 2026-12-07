import wave, struct, os
p = r"E:\java-training\workspace\docs\implementation-review\api\_test_audio.wav"
w = wave.open(p,'wb'); w.setnchannels(1); w.setsampwidth(2); w.setframerate(8000)
frames=b''.join(struct.pack('<h', int(1000*__import__('math').sin(2*3.14159265*440*i/8000))) for i in range(8000))
w.writeframes(frames); w.close()
print(os.path.getsize(p))
