"""Giải mã hiệu ứng SMAF (Yamaha ADPCM 4 bit) thành WAV."""
import struct,wave,glob,os,sys
STEP=[230,230,230,230,307,409,512,614]
RATE={0:4000,1:8000,2:11025,3:22050,4:44100}
def dec(d,low=False):
    s=0;q=127;o=[]
    for b in d:
        for n in ((b&15,b>>4) if low else (b>>4,b&15)):
            k=n&7;v=q*(2*k+1)>>3
            s=max(-32768,min(32767,s+(-v if n&8 else v)));q=max(127,min(24576,q*STEP[k]>>8));o.append(s)
    return o
def conv(p):
    b=open(p,'rb').read();a=b.index(b'ATR\0')+8;r=RATE[b[a+2]&15];assert b[a+2]&0xf0==0x10,hex(b[a+2])
    w=b.index(b'Awa\1');n=struct.unpack('>I',b[w+4:w+8])[0];return r,b[w+8:w+8+n]
def rough(o):
    e=sum(x*x for x in o)+1;return sum((o[i]-o[i-1])**2 for i in range(1,len(o)))/e
if __name__=='__main__':
    src,out=sys.argv[1:3];t=[0,0]
    for p in sorted(glob.glob(src+'/EFF_*_MMF')):
        r,d=conv(p);x,y=dec(d),dec(d,True);t[0]+=rough(x);t[1]+=rough(y)
        print(os.path.basename(p),r,len(x)/r,'peak',max(map(abs,x)),'%.2f %.2f'%(rough(x),rough(y)))
        w=wave.open(out+'/'+os.path.basename(p)[:-4]+'.wav','wb');w.setparams((1,2,r,0,'NONE',''));w.writeframes(struct.pack('<%dh'%len(x),*x));w.close()
    print(t)
