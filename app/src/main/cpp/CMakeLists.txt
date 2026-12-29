cmake_minimum_required(VERSION 3.22)
project(dictator C)

# GigaAM engine without ONNX Runtime, see gigaam/gigaam.h. All of the arithmetic is in this one file, so it is
# optimised fully in every build type; without that, recognition is tens of times slower.
add_library(dictator_gigaam SHARED gigaam/gigaam.c gigaam/gigaam_jni.c)
target_compile_definitions(dictator_gigaam PRIVATE _GNU_SOURCE)
target_compile_options(dictator_gigaam PRIVATE -O3 -ffp-contract=fast -fvisibility=hidden -Wall)
target_link_libraries(dictator_gigaam PRIVATE m)
