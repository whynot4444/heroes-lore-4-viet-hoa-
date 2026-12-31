/*
    MMPX pixel-art magnification
    Copyright 2020 Morgan McGuire & Mara Gagiu.
    Available under the MIT license.
    https://casual-effects.com/research/McGuire2021PixelArt/index.html
    Adapted: correct border clamping, row ranges for threads.
*/
#include "upscale.h"
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <condition_variable>
#include <functional>
#include <mutex>
#include <thread>
namespace upscale {
using u32=uint32_t;
static inline u32 luma(u32 c) {return ((c>>16)&255)+((c>>8)&255)+(c&255);}
static inline bool eq2(u32 b,u32 a,u32 c) {return b==a && b==c;}
static inline bool eq3(u32 b,u32 a,u32 c,u32 d) {return b==a && b==c && b==d;}
static inline bool eq4(u32 b,u32 a,u32 c,u32 d,u32 e) {return b==a && b==c && b==d && b==e;}
static inline bool any3(u32 b,u32 a,u32 c,u32 d) {return b==a || b==c || b==d;}
static inline bool none2(u32 b,u32 a,u32 c) {return b!=a && b!=c;}
static inline bool none4(u32 b,u32 a,u32 c,u32 d,u32 e) {return b!=a && b!=c && b!=d && b!=e;}
static void rows(const u32* image,int w,int h,u32* out,int from,int to) {
    // Seven clamped rows with three clamped pixels on both sides: no bounds checks inside.
    const int pad=3,stride=w+2*pad;std::vector<u32> window(size_t(stride)*7);
    auto load=[&](int slot,int y) {
        const u32* s=image+size_t(std::clamp(y,0,h-1))*w;u32* d=&window[size_t(slot)*stride];
        for(int i=0;i<pad;i++){d[i]=s[0];d[pad+w+i]=s[w-1];}
        std::copy(s,s+w,d+pad);
    };
    for(int y=from;y<to;y++) {
        for(int k=-3;k<=3;k++)if(y==from || k==3)load((y+k+7)%7,y+k);
        const u32* r[7];for(int k=-3;k<=3;k++)r[k+3]=&window[size_t((y+k+7)%7)*stride]+pad;
        const u32 *y3=r[0],*y2=r[1],*y1=r[2],*y0=r[3],*b1=r[4],*b2=r[5],*b3=r[6];
        u32 *top=out+size_t(y)*4*w,*bottom=top+2*w;
        for(int x=0;x<w;x++) {
            const u32 A=y1[x-1],B=y1[x],C=y1[x+1],D=y0[x-1],E=y0[x],F=y0[x+1],G=b1[x-1],H=b1[x],I=b1[x+1];
            u32 J=E,K=E,L=E,M=E;
            if(((A^E)|(B^E)|(C^E)|(D^E)|(F^E)|(G^E)|(H^E)|(I^E))!=0) {
                const u32 P=y2[x],S=b2[x],Q=y0[x-2],R=y0[x+2],Bl=luma(B),Dl=luma(D),El=luma(E),Fl=luma(F),Hl=luma(H);
                if((D==B && D!=H && D!=F) && (El>=Dl || E==A) && any3(E,A,C,G) && (El<Dl || A!=D || E!=P || E!=Q))J=D;
                if((B==F && B!=D && B!=H) && (El>=Bl || E==C) && any3(E,A,C,I) && (El<Bl || C!=B || E!=P || E!=R))K=B;
                if((H==D && H!=F && H!=B) && (El>=Hl || E==G) && any3(E,A,G,I) && (El<Hl || G!=H || E!=S || E!=Q))L=H;
                if((F==H && F!=B && F!=D) && (El>=Fl || E==I) && any3(E,C,G,I) && (El<Fl || I!=H || E!=R || E!=S))M=F;
                if(E!=F && eq4(E,C,I,D,Q) && eq2(F,B,H) && F!=y0[x+3])K=M=F;
                if(E!=D && eq4(E,A,G,F,R) && eq2(D,B,H) && D!=y0[x-3])J=L=D;
                if(E!=H && eq4(E,G,I,B,P) && eq2(H,D,F) && H!=b3[x])L=M=H;
                if(E!=B && eq4(E,A,C,H,S) && eq2(B,D,F) && B!=y3[x])J=K=B;
                if(Bl<El && eq4(E,G,H,I,S) && none4(E,A,D,C,F))J=K=B;
                if(Hl<El && eq4(E,A,B,C,P) && none4(E,D,G,I,F))L=M=H;
                if(Fl<El && eq4(E,A,D,G,Q) && none4(E,B,C,I,H))K=M=F;
                if(Dl<El && eq4(E,C,F,I,R) && none4(E,B,A,G,H))J=L=D;
                if(H!=B) {
                    if(H!=A && H!=E && H!=C) {
                        if(eq3(H,G,F,R) && none2(H,D,y1[x+2]))L=M;
                        if(eq3(H,I,D,Q) && none2(H,F,y1[x-2]))M=L;
                    }
                    if(B!=I && B!=G && B!=E) {
                        if(eq3(B,A,F,R) && none2(B,D,b1[x+2]))J=K;
                        if(eq3(B,C,D,Q) && none2(B,F,b1[x-2]))K=J;
                    }
                }
                if(F!=D) {
                    if(D!=I && D!=E && D!=C) {
                        if(eq3(D,A,H,S) && none2(D,B,b2[x+1]))J=L;
                        if(eq3(D,G,B,P) && none2(D,H,y2[x+1]))L=J;
                    }
                    if(F!=E && F!=A && F!=G) {
                        if(eq3(F,C,H,S) && none2(F,B,b2[x-1]))K=M;
                        if(eq3(F,I,B,P) && none2(F,H,y2[x-1]))M=K;
                    }
                }
            }
            top[2*x]=J;top[2*x+1]=K;bottom[2*x]=L;bottom[2*x+1]=M;
        }
    }
}
class Pool {
    std::vector<std::thread> threads;std::mutex lock;std::condition_variable wake,done;
    std::function<void(int)> job;int count=0,pending=0;unsigned ticket=0;std::atomic<int> next{0};bool stop=false;
    void work() {for(int i;(i=next.fetch_add(1))<count;)job(i);}
public:
    Pool() {
        int extra=std::clamp(int(std::thread::hardware_concurrency())-1,0,3);
        for(int t=0;t<extra;t++)threads.emplace_back([this] {
            unsigned seen=0;
            for(;;) {
                {std::unique_lock<std::mutex> hold(lock);wake.wait(hold,[&]{return stop || ticket!=seen;});if(stop)return;seen=ticket;}
                work();
                {std::lock_guard<std::mutex> hold(lock);if(--pending==0)done.notify_one();}
            }
        });
    }
    ~Pool() {{std::lock_guard<std::mutex> hold(lock);stop=true;}wake.notify_all();for(auto& t:threads)t.join();}
    void run(int pieces,std::function<void(int)> f) {
        {std::lock_guard<std::mutex> hold(lock);job=std::move(f);count=pieces;next=0;pending=int(threads.size());ticket++;}
        wake.notify_all();work();
        std::unique_lock<std::mutex> hold(lock);done.wait(hold,[&]{return pending==0;});
    }
};
static Pool& pool() {static Pool p;return p;}
void crisp2x(const u32* in,int w,int h,std::vector<u32>& out) {
    if(w<1 || h<1){out.clear();return;}
    out.resize(size_t(w)*h*4);int pieces=std::min(16,h);
    pool().run(pieces,[&](int i){rows(in,w,h,out.data(),h*i/pieces,h*(i+1)/pieces);});
}

// Edge rule after Hyllian's published xBR description: at each corner compare the contrast along
// both diagonals; when the edge cuts the corner, cover it with the nearer neighbour.
struct Yuv {int y,u,v;};
static inline Yuv convert(u32 c) {
    int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
    return {(77*r+150*g+29*b)>>8,(-43*r-85*g+128*b)>>8,(128*r-107*g-21*b)>>8};
}
static inline int dist(const Yuv& a,const Yuv& b) {return 6*std::abs(a.y-b.y)+std::abs(a.u-b.u)+std::abs(a.v-b.v);}
static inline u32 mix(u32 a,u32 b,int t) { // t 0..256
    u32 rb=((a&0xff00ff)*(256-t)+(b&0xff00ff)*t)>>8,g=((a&0x00ff00)*(256-t)+(b&0x00ff00)*t)>>8;
    return 0xff000000|(rb&0xff00ff)|(g&0x00ff00);
}
struct Masks {int n=0;int cover[4][25];};
static Masks buildMasks(int n) {
    Masks m;m.n=n;
    for(int y=0;y<n;y++)for(int x=0;x<n;x++) {
        float u=(x+.5f)/n,v=(y+.5f)/n;
        auto edge=[&](float a,float b,float c){float d=(a*u+b*v-c)/std::sqrt(a*a+b*b)*n+.5f;return std::clamp(d,0.f,1.f);};
        float diagonal=edge(1,1,1.5f),flat=edge(1,2,2.f),steep=edge(2,1,2.f);
        float value[4]={diagonal,std::max(diagonal,flat),std::max(diagonal,steep),std::max(diagonal,std::max(flat,steep))};
        for(int k=0;k<4;k++)m.cover[k][y*n+x]=int(value[k]*256+.5f);
    }
    return m;
}
static void smoothRows(const u32* image,const std::vector<Yuv>& yuv,int w,int h,const Masks& masks,u32* out,int from,int to) {
    const int n=masks.n,equal=60;
    for(int y=from;y<to;y++) {
        int cy[5];for(int k=-2;k<=2;k++)cy[k+2]=std::clamp(y+k,0,h-1)*w;
        for(int x=0;x<w;x++) {
            u32 cell[25];const u32 e=image[y*w+x];
            for(int k=0;k<n*n;k++)cell[k]=e;
            int cx[5];for(int k=-2;k<=2;k++)cx[k+2]=std::clamp(x+k,0,w-1);
            bool plain=true;
            for(int j=1;j<4 && plain;j++)for(int i=1;i<4;i++)if(image[cy[j]+cx[i]]!=e){plain=false;break;}
            if(!plain)for(int q=0;q<4;q++) {
                // (i,j) in the frame where the examined corner is bottom right
                auto at=[&](int i,int j) {int a=i,b=j;for(int k=0;k<q;k++){int t=a;a=-b;b=t;}return cy[b+2]+cx[a+2];};
                int f=at(1,0),d=at(0,1);
                if(image[f]==e && image[d]==e)continue;
                const Yuv &E=yuv[at(0,0)],&F=yuv[f],&H=yuv[d],&I=yuv[at(1,1)],&C=yuv[at(1,-1)],&G=yuv[at(-1,1)],
                    &B=yuv[at(0,-1)],&D=yuv[at(-1,0)],&F4=yuv[at(2,0)],&I4=yuv[at(2,1)],&H5=yuv[at(0,2)],&I5=yuv[at(1,2)];
                int across=dist(E,C)+dist(E,G)+dist(I,F4)+dist(I,H5)+4*dist(H,F);
                int along=dist(H,D)+dist(H,I5)+dist(F,I4)+dist(F,B)+4*dist(E,I);
                if(across>=along)continue;
                bool allowed=(dist(F,B)>equal && dist(F,C)>equal) || (dist(H,D)>equal && dist(H,G)>equal) ||
                    (dist(E,I)<=equal && ((dist(F,F4)>equal && dist(F,I4)>equal) || (dist(H,H5)>equal && dist(H,I5)>equal))) ||
                    dist(E,G)<=equal || dist(E,C)<=equal;
                if(!allowed)continue;
                u32 color=dist(E,F)<=dist(E,H)?image[f]:image[d];
                int fg=dist(F,G),hc=dist(H,C),kind=0;
                if(2*fg<=hc && dist(E,G)>equal && dist(D,G)>equal)kind|=1;
                if(fg>=2*hc && dist(E,C)>equal && dist(B,C)>equal)kind|=2;
                for(int b=0;b<n;b++)for(int a=0;a<n;a++) {
                    int t=masks.cover[kind][b*n+a];if(!t)continue;
                    int px=a,py=b;for(int k=0;k<q;k++){int s=px;px=n-1-py;py=s;}
                    cell[py*n+px]=mix(cell[py*n+px],color,t);
                }
            }
            for(int j=0;j<n;j++)std::copy(cell+j*n,cell+(j+1)*n,out+(size_t(y)*n+j)*w*n+size_t(x)*n);
        }
    }
}
static const Masks& masksFor(int factor) {
    static const std::vector<Masks> all=[]{std::vector<Masks> m;for(int n=2;n<=5;n++)m.push_back(buildMasks(n));return m;}();
    return all[size_t(std::clamp(factor,2,5)-2)];
}
void smooth(const u32* in,int w,int h,int factor,std::vector<u32>& out) {
    if(w<1 || h<1){out.clear();return;}
    const Masks& masks=masksFor(factor);factor=masks.n;
    static std::vector<Yuv> yuv;yuv.resize(size_t(w)*h);out.resize(size_t(w)*h*factor*factor);
    int pieces=std::min(24,h);
    pool().run(pieces,[&](int i){for(int k=h*i/pieces*w,e=h*(i+1)/pieces*w;k<e;k++)yuv[k]=convert(in[k]);});
    pool().run(pieces,[&](int i){smoothRows(in,yuv,w,h,masks,out.data(),h*i/pieces,h*(i+1)/pieces);});
}
void smoothHere(const u32* in,int w,int h,int factor,std::vector<u32>& out) {
    if(w<1 || h<1){out.clear();return;}
    const Masks& masks=masksFor(factor);factor=masks.n;
    thread_local std::vector<Yuv> yuv;yuv.resize(size_t(w)*h);out.resize(size_t(w)*h*factor*factor);
    for(int k=0;k<w*h;k++)yuv[size_t(k)]=convert(in[k]);
    smoothRows(in,yuv,w,h,masks,out.data(),0,h);
}

struct Slot {Image input,shown;int factor=1;bool crisp=false,queued=false,ready=false;Image output;};
class Worker {
    std::mutex lock;std::condition_variable wake;Slot slots[2];bool stop=false;std::thread thread;
    void loop() {
        for(;;) {
            int which=-1;Image in;int factor=1;bool crisp=false;
            {
                std::unique_lock<std::mutex> hold(lock);
                wake.wait(hold,[&]{return stop || slots[0].queued || slots[1].queued;});
                if(stop)return;
                which=slots[0].queued?0:1;auto& s=slots[which];
                std::swap(in,s.input);factor=s.factor;crisp=s.crisp;s.queued=false;
            }
            Image out;
            if(factor<2) out=std::move(in);
            else {
                out.width=in.width*factor;out.height=in.height*factor;
                if(crisp && factor==2)crisp2x(in.px.data(),in.width,in.height,out.px);
                else smooth(in.px.data(),in.width,in.height,factor,out.px);
            }
            std::lock_guard<std::mutex> hold(lock);slots[which].output=std::move(out);slots[which].ready=true;
        }
    }
public:
    Worker():thread([this]{loop();}) {}
    ~Worker() {{std::lock_guard<std::mutex> hold(lock);stop=true;}wake.notify_all();thread.join();}
    void submit(int which,const u32* px,int w,int h,int factor,bool crisp) {
        auto& s=slots[which];const size_t size=size_t(w)*h;
        // "shown" belongs to the caller's thread: the last picture handed over.
        bool same=s.shown.width==w && s.shown.height==h && s.shown.px.size()==size && std::equal(px,px+size,s.shown.px.begin());
        std::lock_guard<std::mutex> hold(lock);
        if(same && s.factor==factor && s.crisp==crisp)return;
        if(s.queued)return; // the worker is behind; the newest picture goes in next time
        s.shown.width=w;s.shown.height=h;s.shown.px.assign(px,px+size);
        s.input=s.shown;s.factor=factor;s.crisp=crisp;s.queued=true;wake.notify_one();
    }
    bool take(int which,Image& result) {
        std::lock_guard<std::mutex> hold(lock);auto& s=slots[which];
        if(!s.ready)return false;
        std::swap(result,s.output);s.ready=false;return true;
    }
};
static Worker& worker() {static Pool& first=pool();(void)first;static Worker w;return w;}
void submit(int slot,const u32* px,int w,int h,int factor,bool crisp) {if(w>0 && h>0)worker().submit(slot,px,w,h,factor,crisp);}
bool take(int slot,Image& result) {return worker().take(slot,result);}
}
