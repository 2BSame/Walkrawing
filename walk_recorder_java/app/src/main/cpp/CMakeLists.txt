# 폰에서 소리 내기(2-5): FluidSynth(받은 안드로이드 빌드) + LAME(소스로 빌드) + JNI 연결(walkrawing_audio)
# 외부 파일은 tools/fetch_native.py가 third_party·jniLibs에 풀어 둔다.
cmake_minimum_required(VERSION 3.22.1)
project(walkrawing_audio C)

set(THIRD ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
set(JNILIBS ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI})
if(NOT EXISTS ${JNILIBS}/libfluidsynth.so OR NOT EXISTS ${THIRD}/lame/libmp3lame/lame.c)
    message(FATAL_ERROR "FluidSynth·LAME 파일이 없습니다: tools/fetch_native.py를 먼저 돌리세요")
endif()

# ---- FluidSynth 2.6.2(미리 빌드된 것) ----
add_library(fluidsynth SHARED IMPORTED)
set_target_properties(fluidsynth PROPERTIES IMPORTED_LOCATION ${JNILIBS}/libfluidsynth.so)
add_library(sndfile SHARED IMPORTED)                         # 국악 녹음(Ogg) 읽기
set_target_properties(sndfile PROPERTIES IMPORTED_LOCATION ${JNILIBS}/libsndfile.so)

# ---- LAME 3.100: 인코더만(mpglib 디코더 없이) ----
file(GLOB LAME_SRC ${THIRD}/lame/libmp3lame/*.c)
add_library(mp3lame SHARED ${LAME_SRC})
target_include_directories(mp3lame PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/lame_config ${THIRD}/lame/include ${THIRD}/lame/libmp3lame)
target_compile_definitions(mp3lame PRIVATE HAVE_CONFIG_H)
# 곱셈·덧셈을 한 번에 합치지 않게(-ffp-contract=off): PC(x86) LAME과 계산 순서를 가깝게
target_compile_options(mp3lame PRIVATE -O2 -ffp-contract=off -w)
target_link_libraries(mp3lame m)

# ---- JNI 연결 ----
add_library(walkrawing_audio SHARED walkrawing_audio.c)
target_include_directories(walkrawing_audio PRIVATE ${THIRD}/fluidsynth/include ${THIRD}/lame/include)
target_link_libraries(walkrawing_audio fluidsynth sndfile mp3lame log)
