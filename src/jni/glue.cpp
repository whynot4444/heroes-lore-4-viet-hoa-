#include <jni.h>
#include <vector>
#include "upscale.h"
extern "C" JNIEXPORT void JNICALL
Java_vn_viethoa_hl4_Upscale_run(JNIEnv* env, jclass, jintArray in, jint w, jint h, jint factor, jboolean crisp, jintArray out) {
    static std::vector<uint32_t> src, dst;   // chỉ một luồng vẽ gọi vào
    if (w < 1 || h < 1 || factor < 2 || factor > 5) return;
    const size_t n = size_t(w) * h;
    if (size_t(env->GetArrayLength(in)) < n || size_t(env->GetArrayLength(out)) < n * factor * factor) return;
    src.resize(n);
    env->GetIntArrayRegion(in, 0, jsize(n), reinterpret_cast<jint*>(src.data()));
    if (crisp && factor == 2) upscale::crisp2x(src.data(), w, h, dst);
    else upscale::smooth(src.data(), w, h, factor, dst);
    env->SetIntArrayRegion(out, 0, jsize(dst.size()), reinterpret_cast<const jint*>(dst.data()));
}
