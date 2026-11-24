/* LAME 3.100을 안드로이드(NDK, clang)로 빌드하는 설정. configure 대신 직접 적는다. */
#ifndef WALKRAWING_LAME_CONFIG_H
#define WALKRAWING_LAME_CONFIG_H

#define PACKAGE "lame"
#define VERSION "3.100"
#define STDC_HEADERS 1
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIMITS_H 1
#define HAVE_STRING_H 1
#define HAVE_STDLIB_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_UNISTD_H 1
#define HAVE_MEMORY_H 1
#define USE_FAST_LOG 1
#define LAME_LIBRARY_BUILD 1

#include <stdint.h>
typedef float ieee754_float32_t;
#define HAVE_IEEE754_FLOAT32_T 1

#endif
