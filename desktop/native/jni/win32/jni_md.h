/* JNI machine-dependent types for Windows (x86-64), as defined by the JNI specification
 * (Oracle/OpenJDK include/win32/jni_md.h): used to cross-compile fxstudio.dll with MinGW. */
#ifndef _JAVASOFT_JNI_MD_H_
#define _JAVASOFT_JNI_MD_H_
#define JNIEXPORT __declspec(dllexport)
#define JNIIMPORT __declspec(dllimport)
#define JNICALL __stdcall
typedef int jint;
typedef long long jlong;
typedef signed char jbyte;
#endif
