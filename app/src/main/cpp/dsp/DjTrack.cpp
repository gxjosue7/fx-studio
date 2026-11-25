#include "DjTrack.h"

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <string>
#include "FileUtf8.h"
#else
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

#include <cmath>
#include <cstring>

namespace fx {

namespace {
constexpr char kMagic[8] = {'F', 'X', 'D', 'J', 'P', 'C', 'M', '1'};
struct Header {
    char magic[8];
    int32_t sampleRate;
    int32_t channels;
    int64_t frames;
    int32_t complete;
    int32_t reserved[9];
};
static_assert(sizeof(Header) <= DjTrack::kHeaderBytes, "header too large");
}  // namespace

#ifdef _WIN32
// Desktop (Windows) build: same file format and lifetime, mapped with CreateFileMapping.
// Every handle shares read, write and delete: a deck keeps its cache open for writing while the
// Studio (or the other deck) opens the same file, and the finished cache is renamed while open.
namespace {
std::wstring widen(const char* p) { return utf8ToWide(p); }
void* mapFile(HANDLE f, size_t bytes, bool writable, HANDLE& mapping) {
    mapping = CreateFileMappingW(f, nullptr, writable ? PAGE_READWRITE : PAGE_READONLY, (DWORD)((uint64_t)bytes >> 32),
                                 (DWORD)(bytes & 0xffffffffu), nullptr);
    if (!mapping) return nullptr;
    void* m = MapViewOfFile(mapping, writable ? FILE_MAP_WRITE : FILE_MAP_READ, 0, 0, bytes);
    if (!m) { CloseHandle(mapping); mapping = nullptr; }
    return m;
}
}  // namespace

DjTrack* DjTrack::create(const char* path, float sampleRate, int64_t capacityFrames) {
    if (!path || capacityFrames <= 0 || !(sampleRate >= 8000.0f && sampleRate <= 192000.0f)) return nullptr;
    HANDLE f = CreateFileW(widen(path).c_str(), GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (f == INVALID_HANDLE_VALUE) return nullptr;
    const size_t bytes = (size_t)kHeaderBytes + (size_t)capacityFrames * 2 * sizeof(int16_t);
    HANDLE mapping = nullptr;
    void* m = mapFile(f, bytes, true, mapping);  // the mapping extends the file to its size
    if (!m) { CloseHandle(f); return nullptr; }
    auto* t = new DjTrack();
    t->winFile_ = f;
    t->winMap_ = mapping;
    t->map_ = m;
    t->mapBytes_ = bytes;
    t->writable_ = true;
    t->capacity_ = capacityFrames;
    t->sampleRate_ = sampleRate;
    t->pcm_ = reinterpret_cast<int16_t*>(static_cast<char*>(m) + kHeaderBytes);
    t->writeHeader();
    return t;
}

DjTrack* DjTrack::open(const char* path) {
    if (!path) return nullptr;
    HANDLE f = CreateFileW(widen(path).c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (f == INVALID_HANDLE_VALUE) return nullptr;
    LARGE_INTEGER size {};
    Header h {};
    DWORD got = 0;
    if (!GetFileSizeEx(f, &size) || size.QuadPart < kHeaderBytes || !ReadFile(f, &h, sizeof(h), &got, nullptr) || got != sizeof(h) ||
        std::memcmp(h.magic, kMagic, 8) != 0 || h.channels != 2 || h.complete != 1 || h.frames <= 0 || h.sampleRate < 8000 ||
        h.sampleRate > 192000) {
        CloseHandle(f);
        return nullptr;
    }
    const size_t need = (size_t)kHeaderBytes + (size_t)h.frames * 2 * sizeof(int16_t);
    if ((uint64_t)size.QuadPart < need) { CloseHandle(f); return nullptr; }
    HANDLE mapping = nullptr;
    void* m = mapFile(f, need, false, mapping);
    if (!m) { CloseHandle(f); return nullptr; }
    auto* t = new DjTrack();
    t->winFile_ = f;
    t->winMap_ = mapping;
    t->map_ = m;
    t->mapBytes_ = need;
    t->capacity_ = h.frames;
    t->sampleRate_ = (float)h.sampleRate;
    t->pcm_ = reinterpret_cast<int16_t*>(static_cast<char*>(m) + kHeaderBytes);
    t->available_.store(h.frames);
    t->complete_.store(true);
    return t;
}
#else
DjTrack* DjTrack::create(const char* path, float sampleRate, int64_t capacityFrames) {
    if (!path || capacityFrames <= 0 || !(sampleRate >= 8000.0f && sampleRate <= 192000.0f)) return nullptr;
    const int fd = ::open(path, O_RDWR | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return nullptr;
    const size_t bytes = (size_t)kHeaderBytes + (size_t)capacityFrames * 2 * sizeof(int16_t);
    if (::ftruncate(fd, (off_t)bytes) != 0) { ::close(fd); return nullptr; }
    void* m = ::mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (m == MAP_FAILED) { ::close(fd); return nullptr; }
    auto* t = new DjTrack();
    t->fd_ = fd;
    t->map_ = m;
    t->mapBytes_ = bytes;
    t->writable_ = true;
    t->capacity_ = capacityFrames;
    t->sampleRate_ = sampleRate;
    t->pcm_ = reinterpret_cast<int16_t*>(static_cast<char*>(m) + kHeaderBytes);
    t->writeHeader();
    return t;
}

DjTrack* DjTrack::open(const char* path) {
    if (!path) return nullptr;
    const int fd = ::open(path, O_RDONLY);
    if (fd < 0) return nullptr;
    struct stat st {};
    if (::fstat(fd, &st) != 0 || st.st_size < kHeaderBytes) { ::close(fd); return nullptr; }
    Header h {};
    if (::pread(fd, &h, sizeof(h), 0) != (ssize_t)sizeof(h) || std::memcmp(h.magic, kMagic, 8) != 0 || h.channels != 2 ||
        h.complete != 1 || h.frames <= 0 || h.sampleRate < 8000 || h.sampleRate > 192000) {
        ::close(fd);
        return nullptr;
    }
    const size_t need = (size_t)kHeaderBytes + (size_t)h.frames * 2 * sizeof(int16_t);
    if ((size_t)st.st_size < need) { ::close(fd); return nullptr; }
    void* m = ::mmap(nullptr, need, PROT_READ, MAP_SHARED, fd, 0);
    if (m == MAP_FAILED) { ::close(fd); return nullptr; }
    auto* t = new DjTrack();
    t->fd_ = fd;
    t->map_ = m;
    t->mapBytes_ = need;
    t->capacity_ = h.frames;
    t->sampleRate_ = (float)h.sampleRate;
    t->pcm_ = reinterpret_cast<int16_t*>(static_cast<char*>(m) + kHeaderBytes);
    t->available_.store(h.frames);
    t->complete_.store(true);
    return t;
}

#endif

DjTrack* DjTrack::fromPcm(const int16_t* stereo, int64_t frames, float sampleRate) {
    if (!stereo || frames <= 0) return nullptr;
    auto* t = new DjTrack();
    t->mem_.assign(stereo, stereo + frames * 2);
    t->mem_.resize((size_t)frames * 2 + 8, 0);  // guard samples for interpolation
    t->pcm_ = t->mem_.data();
    t->capacity_ = frames;
    t->sampleRate_ = sampleRate;
    t->available_.store(frames);
    t->complete_.store(true);
    return t;
}

DjTrack::~DjTrack() {
#ifdef _WIN32
    if (map_) UnmapViewOfFile(map_);
    if (winMap_) CloseHandle((HANDLE)winMap_);
    if (winFile_) CloseHandle((HANDLE)winFile_);
#else
    if (map_) ::munmap(map_, mapBytes_);
    if (fd_ >= 0) ::close(fd_);
#endif
}

void DjTrack::release() {
    if (refs_.fetch_sub(1, std::memory_order_acq_rel) == 1) delete this;
}

int DjTrack::append(const int16_t* stereo, int frames) {
    if (!writable_ || complete() || !stereo || frames <= 0) return 0;
    const int64_t at = available_.load(std::memory_order_relaxed);
    const int64_t n = std::min<int64_t>(frames, capacity_ - at);
    if (n <= 0) return 0;
    std::memcpy(pcm_ + at * 2, stereo, (size_t)n * 2 * sizeof(int16_t));
    available_.store(at + n, std::memory_order_release);  // readers see the samples before the count
    return (int)n;
}

void DjTrack::finish() {
    if (!writable_ || complete()) return;
    complete_.store(true, std::memory_order_release);
    writeHeader();
#ifdef _WIN32
    FlushViewOfFile(map_, (SIZE_T)kHeaderBytes);
#else
    ::msync(map_, (size_t)kHeaderBytes, MS_ASYNC);
#endif
}

void DjTrack::setMarks(double cueSeconds, const double* hotSeconds, int count) {
    markCue_.store(std::isfinite(cueSeconds) && cueSeconds > 0.0 ? cueSeconds : 0.0, std::memory_order_relaxed);
    for (int i = 0; i < kMarks; ++i) {
        const double v = (hotSeconds && i < count && std::isfinite(hotSeconds[i])) ? hotSeconds[i] : -1.0;
        markHot_[i].store(v >= 0.0 ? v : -1.0, std::memory_order_relaxed);
    }
}

void DjTrack::writeHeader() {
    if (!writable_) return;
    Header h {};
    std::memcpy(h.magic, kMagic, 8);
    h.sampleRate = (int32_t)sampleRate_;
    h.channels = 2;
    h.frames = complete() ? available() : 0;
    h.complete = complete() ? 1 : 0;
    std::memcpy(map_, &h, sizeof(h));
}

}  // namespace fx
