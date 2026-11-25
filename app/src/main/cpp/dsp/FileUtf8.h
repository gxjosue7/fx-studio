// UTF-8 file names everywhere: Android/Linux take them as is; Windows (desktop build) needs the
// wide-character API, otherwise folders like "C:\Users\Josué" fail to open.
#pragma once

#include <cstdio>

#ifdef _WIN32
#include <string>
#include <wchar.h>
extern "C" __declspec(dllimport) int __stdcall MultiByteToWideChar(unsigned, unsigned long, const char*, int, wchar_t*, int);
#endif

namespace fx {

#ifdef _WIN32
inline std::wstring utf8ToWide(const char* p) {
    const int n = MultiByteToWideChar(65001u /* CP_UTF8 */, 0, p, -1, nullptr, 0);
    std::wstring w(n > 0 ? (size_t)n : 1, L'\0');
    if (n > 0) MultiByteToWideChar(65001u, 0, p, -1, &w[0], n);
    return w;
}
inline std::FILE* fileOpen(const char* path, const char* mode) {
    const std::wstring m = utf8ToWide(mode);
    return _wfopen(utf8ToWide(path).c_str(), m.c_str());
}
inline int fileRemove(const char* path) { return _wremove(utf8ToWide(path).c_str()); }
#else
inline std::FILE* fileOpen(const char* path, const char* mode) { return std::fopen(path, mode); }
inline int fileRemove(const char* path) { return std::remove(path); }
#endif

}  // namespace fx
