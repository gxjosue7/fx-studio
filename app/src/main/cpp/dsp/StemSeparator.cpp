#include "StemSeparator.h"

#include <algorithm>
#include <cmath>
#include <vector>

#include "DspCore.h"

namespace fx {

namespace {
constexpr float FLATP = 3.0f, SG = 0.5f, KICK = 1.0f, SHARP = 1.5f;
constexpr int N = 2048, H = 512, HALF = N / 2 + 1, T = 31, MID = T / 2, FW = 17, TS = 5;  // long (0.36 s) and short (58 ms) time medians
}

bool separateStems(const int16_t* in, int64_t frames, float sr, const StemSink& sink, std::atomic<float>* progress,
                   const std::atomic<bool>* cancel) {
    if (!in || frames <= 0) return false;
    Fft fft;
    fft.prepare(N);
    std::vector<float> win(N);
    for (int i = 0; i < N; ++i) win[(size_t)i] = 0.5f - 0.5f * std::cos(kTwoPi * (float)i / (float)N);  // periodic Hann
    const float olaNorm = 1.0f / 1.5f;  // Σ w² at 75 % overlap
    // rings: packed spectrum X = FFT(L + iR) and mid magnitude, per frame
    std::vector<float> ringRe((size_t)T * N), ringIm((size_t)T * N), ringMag((size_t)T * HALF);
    std::vector<float> re(N), im(N), tmp(T), med(FW);
    // per-bin weights
    std::vector<float> wBass(HALF), wVoice(HALF);
    for (int k = 0; k < HALF; ++k) {
        const float f = (float)k * sr / (float)N;
        wBass[(size_t)k] = f <= 120.0f ? 1.0f : f >= 250.0f ? 0.0f : 0.5f + 0.5f * std::cos(kPi * (f - 120.0f) / 130.0f);
        float v = f < 150.0f ? 0.0f : f < 250.0f ? (f - 150.0f) / 100.0f : 1.0f;
        if (f > 6000.0f) v *= f >= 10000.0f ? 0.0f : 0.5f + 0.5f * std::cos(kPi * (f - 6000.0f) / 4000.0f);
        wVoice[(size_t)k] = v;
    }
    // overlap-add accumulators for drums, bass, vocals (packed L + iR: real = L, imag = R)
    std::vector<float> olaRe((size_t)3 * N, 0.0f), olaIm((size_t)3 * N, 0.0f);
    std::vector<int16_t> outBuf((size_t)4 * H * 2);
    std::vector<float> mh(HALF), mDr(HALF), mBa(HALF), mVo(HALF);
    // frame f covers input [f·H − (N − H), f·H + H): every sample gets the full 4-frame overlap
    const int64_t first = -(int64_t)(N - H);
    const int64_t totalFrames = (frames + (N - H)) / H + 1 + MID;
    int64_t emitted = 0;
    for (int64_t f = 0; f < totalFrames; ++f) {
        if (cancel && cancel->load(std::memory_order_relaxed)) return false;
        // ---- analysis of frame f ----
        const int64_t s0 = first + f * H;
        const int slot = (int)(f % T);
        float* xr = ringRe.data() + (size_t)slot * N;
        float* xi = ringIm.data() + (size_t)slot * N;
        for (int i = 0; i < N; ++i) {
            const int64_t p = s0 + i;
            float l = 0.0f, r = 0.0f;
            if (p >= 0 && p < frames) { l = in[p * 2] * (1.0f / 32768.0f); r = in[p * 2 + 1] * (1.0f / 32768.0f); }
            xr[i] = l * win[(size_t)i];
            xi[i] = r * win[(size_t)i];
        }
        fft.transform(xr, xi, false);
        float* mg = ringMag.data() + (size_t)slot * HALF;
        for (int k = 0; k < HALF; ++k) {
            const int nk = (N - k) % N;
            // unpack L_k = (X_k + conj X_{N−k}) / 2, R_k = (X_k − conj X_{N−k}) / 2i
            const float lr = 0.5f * (xr[k] + xr[nk]), li = 0.5f * (xi[k] - xi[nk]);
            const float rr = 0.5f * (xi[k] + xi[nk]), ri = -0.5f * (xr[k] - xr[nk]);
            mg[k] = 0.5f * (std::sqrt(lr * lr + li * li) + std::sqrt(rr * rr + ri * ri));
        }
        // ---- masks for the centre frame c = f − MID ----
        const int64_t c = f - MID;
        if (c < 0) continue;
        const int cs = (int)(c % T);
        const float* cm = ringMag.data() + (size_t)cs * HALF;
        const float* cr = ringRe.data() + (size_t)cs * N;
        const float* ci = ringIm.data() + (size_t)cs * N;
        const int avail = (int)std::min<int64_t>(T, f + 1);
        for (int k = 0; k < HALF; ++k) {
            // ---- two-stage HPSS (Fitzgerald 2010; Tachibana et al. for singing voice) ----
            // long time median  = STABLE harmonic (held notes: bass, keys, pads)
            for (int t = 0; t < avail; ++t) tmp[(size_t)t] = ringMag[(size_t)((f - t) % T) * HALF + k];
            std::nth_element(tmp.begin(), tmp.begin() + avail / 2, tmp.begin() + avail);
            const float hl = tmp[(size_t)(avail / 2)];
            // short time median = harmonic over ~60 ms (also follows a voice with vibrato and syllables)
            int ns = 0;
            float sh[TS];
            for (int t = -TS / 2; t <= TS / 2; ++t) { const int64_t fr = c + t; if (fr >= 0 && fr <= f) sh[ns++] = ringMag[(size_t)(fr % T) * HALF + k]; }
            std::nth_element(sh, sh + ns / 2, sh + ns);
            const float hs = sh[ns / 2];
            // percussive: broadband (frequency median) or a burst above the short-term level (kick over a bass note)
            int nb = 0;
            for (int j = k - FW / 2; j <= k + FW / 2; ++j) if (j >= 0 && j < HALF) med[(size_t)nb++] = cm[j];
            std::nth_element(med.begin(), med.begin() + nb / 2, med.begin() + nb);
            const float pf = med[(size_t)(nb / 2)];
            // in the bass band the reference is the LONG median (bass notes are held, a kick is a burst)
            const float ref = hs + (hl - hs) * wBass[(size_t)k];
            const float pm = std::max(pf, cm[k] - ref);
            const float fl = std::max(0.0f, hs - hl);  // FLUCTUATING harmonic: comes and goes within 0.36 s (voice, melody)
            const float wP = pm * pm, wF = fl * fl, wS = hl * hl, sum = wP + wF + wS;
            // the fluctuating part is split by the local spectral flatness: a voice is peaky (harmonics),
            // snare / hat noise is flat (frequency median close to the bin's own magnitude)
            const float flat = cm[k] > 1e-12f ? std::min(1.0f, pf / cm[k]) : 1.0f;
            const float fn = std::pow(flat, FLATP);
            const float fl0 = sum > 1e-20f ? wF / sum : 0.0f;
            const float wbk = wBass[(size_t)k];
            // in the bass band a short, changing low tone is a kick far more often than a bass line (held notes)
            const float drum = (sum > 1e-20f ? wP / sum : 0.0f) + fl0 * fn + fl0 * (1.0f - fn) * wbk * KICK;
            const float fluct = fl0 * (1.0f - fn) * (1.0f - wbk * KICK);
            const float stable = sum > 1e-20f ? wS / sum : 1.0f;
            // centredness 2·Re(L·R*) / (|L|² + |R|²): soft weight (vocals carry reverb into the sides)
            const int nk = (N - k) % N;
            const float lr = 0.5f * (cr[k] + cr[nk]), li = 0.5f * (ci[k] - ci[nk]);
            const float rr = 0.5f * (ci[k] + ci[nk]), ri = -0.5f * (cr[k] - cr[nk]);
            const float e = lr * lr + li * li + rr * rr + ri * ri;
            float cen = e > 1e-20f ? 2.0f * (lr * rr + li * ri) / e : 0.0f;
            cen = std::max(0.0f, cen);
            const float cw = 0.3f + 0.7f * cen * cen;
            const float wb = wBass[(size_t)k], wv = wVoice[(size_t)k];
            float md = drum, mb = (stable + fluct) * wb, mv = (fluct * cw + stable * std::pow(cen, 4.0f) * SG) * (1.0f - wb) * wv;
            mv = std::min(mv, std::max(0.0f, 1.0f - md - mb));
            // sharpen: each stem's share raised to SHARP and renormalised with "other" (stronger separation)
            const float mo = std::max(0.0f, 1.0f - md - mb - mv);
            const float a = std::pow(md, SHARP), bq = std::pow(mb, SHARP), v = std::pow(mv, SHARP), o = std::pow(mo, SHARP);
            const float z = a + bq + v + o;
            mDr[(size_t)k] = z > 1e-20f ? a / z : 0.0f;
            mBa[(size_t)k] = z > 1e-20f ? bq / z : 0.0f;
            mVo[(size_t)k] = z > 1e-20f ? v / z : 0.0f;
            (void)mh;
        }
        // ---- synthesis: masked packed spectrum → L + iR of each stem, overlap-add ----
        const float* masks[3] = {mDr.data(), mBa.data(), mVo.data()};
        for (int st = 0; st < 3; ++st) {
            const float* m = masks[st];
            for (int k = 0; k < N; ++k) {
                const float w = m[k <= N / 2 ? k : N - k];  // real, symmetric mask keeps L and R separate
                re[(size_t)k] = cr[k] * w;
                im[(size_t)k] = ci[k] * w;
            }
            fft.transform(re.data(), im.data(), true);
            float* oR = olaRe.data() + (size_t)st * N;
            float* oI = olaIm.data() + (size_t)st * N;
            for (int i = 0; i < N; ++i) {
                const float g = win[(size_t)i] * olaNorm;  // Fft's inverse already divides by N
                oR[i] += re[(size_t)i] * g;
                oI[i] += im[(size_t)i] * g;
            }
        }
        // samples [s_c, s_c + H) are complete
        const int64_t sc = first + c * H;
        const int64_t a = std::max<int64_t>(0, sc), b = std::min<int64_t>(frames, sc + H);
        const int cnt = (int)std::max<int64_t>(0, b - a);
        if (cnt > 0) {
            int16_t* q[4] = {outBuf.data(), outBuf.data() + (size_t)H * 2, outBuf.data() + (size_t)H * 4, outBuf.data() + (size_t)H * 6};
            for (int i = 0; i < cnt; ++i) {
                const int o = (int)(a - sc) + i;
                const float dl = olaRe[(size_t)o], dr = olaIm[(size_t)o];
                const float bl = olaRe[(size_t)N + o], br = olaIm[(size_t)N + o];
                const float vl = olaRe[(size_t)2 * N + o], vr = olaIm[(size_t)2 * N + o];
                const int64_t p = a + i;
                const float xl = in[p * 2] * (1.0f / 32768.0f), xr2 = in[p * 2 + 1] * (1.0f / 32768.0f);
                const float ol = xl - dl - bl - vl, orr = xr2 - dr - br - vr;
                auto s16 = [](float v) { return (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, v)) * 32767.0f); };
                q[kStemVocals][i * 2] = s16(vl); q[kStemVocals][i * 2 + 1] = s16(vr);
                q[kStemDrums][i * 2] = s16(dl);  q[kStemDrums][i * 2 + 1] = s16(dr);
                q[kStemBass][i * 2] = s16(bl);   q[kStemBass][i * 2 + 1] = s16(br);
                q[kStemOther][i * 2] = s16(ol);  q[kStemOther][i * 2 + 1] = s16(orr);
            }
            for (int st = 0; st < 4; ++st) if (!sink(st, q[st], cnt)) return false;
            emitted += cnt;
        }
        // shift the accumulators by H
        for (int st = 0; st < 3; ++st) {
            float* oR = olaRe.data() + (size_t)st * N;
            float* oI = olaIm.data() + (size_t)st * N;
            std::move(oR + H, oR + N, oR);
            std::move(oI + H, oI + N, oI);
            std::fill(oR + N - H, oR + N, 0.0f);
            std::fill(oI + N - H, oI + N, 0.0f);
        }
        if (progress && (c & 63) == 0) progress->store((float)std::min(1.0, (double)emitted / (double)frames), std::memory_order_relaxed);
        if (emitted >= frames) break;
    }
    if (progress) progress->store(1.0f);
    return emitted == frames;
}

}  // namespace fx
