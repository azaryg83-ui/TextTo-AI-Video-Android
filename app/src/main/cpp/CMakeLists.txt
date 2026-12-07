cmake_minimum_required(VERSION 3.22.1)
project(videoai_vulkan LANGUAGES CXX)

add_library(videoai_vulkan SHARED videoai_vulkan.cpp)

find_library(log-lib log)
find_library(vulkan-lib vulkan)

target_compile_features(videoai_vulkan PRIVATE cxx_std_17)
target_compile_options(videoai_vulkan PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(videoai_vulkan PRIVATE ${vulkan-lib} ${log-lib})
