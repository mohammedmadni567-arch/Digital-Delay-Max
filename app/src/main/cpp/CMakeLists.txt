cmake_minimum_required(VERSION 3.22.1)
project("ddm_audio")

find_package(oboe REQUIRED CONFIG)

add_library(
    ddm_audio
    SHARED
    AudioEngine.cpp
    JniBridge.cpp
    dsp/DelayEngine.cpp
    dsp/VocalChain.cpp
    dsp/ReverbEngine.cpp
)

target_include_directories(
    ddm_audio
    PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/dsp
)

target_link_libraries(
    ddm_audio
    oboe::oboe
    log
)
