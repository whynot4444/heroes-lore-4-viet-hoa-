#pragma once
#include <cstdint>
#include <vector>
// Pixel-art magnification (MMPX, McGuire & Gagiu 2020, MIT licence) on a small worker pool.
namespace upscale {
// Crisp: MMPX 2x. Keeps every original colour.
void crisp2x(const uint32_t* source,int width,int height,std::vector<uint32_t>& output);
// Smooth: edge-directed interpolation, factor 2..5. Follows contours of shaded artwork.
void smooth(const uint32_t* source,int width,int height,int factor,std::vector<uint32_t>& output);
// The same on the calling thread; safe while the background worker is busy.
void smoothHere(const uint32_t* source,int width,int height,int factor,std::vector<uint32_t>& output);

struct Image {int width=0,height=0;std::vector<uint32_t> px;};
// One background worker, two independent slots (main picture, second screen). Never blocks the game.
// factor 0/1: copy, 2 with crisp=true: MMPX, otherwise smooth.
void submit(int slot,const uint32_t* source,int width,int height,int factor,bool crisp);
bool take(int slot,Image& result); // true when a new picture is ready
}
