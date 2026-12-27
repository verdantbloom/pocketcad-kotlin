cmake_minimum_required(VERSION 3.18)
project(pocketcad_kernel LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
add_compile_options(-ffunction-sections -fdata-sections)

set(MANIFOLD_CBIND ON CACHE BOOL "" FORCE)
set(MANIFOLD_TEST OFF CACHE BOOL "" FORCE)
set(MANIFOLD_PAR OFF CACHE BOOL "" FORCE)
set(MANIFOLD_PYBIND OFF CACHE BOOL "" FORCE)
set(MANIFOLD_DOWNLOADS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
add_subdirectory(third_party/manifold EXCLUDE_FROM_ALL)

add_library(pocketcad_kernel SHARED pocketcad_jni.cpp)
target_link_libraries(pocketcad_kernel PRIVATE manifoldc manifold)

if(ANDROID)
  target_link_options(pocketcad_kernel PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
else()
  # Host build for the JVM tests. Only the JDK headers are needed, not libjvm.
  if(NOT POCKETCAD_JAVA_HOME)
    message(FATAL_ERROR "Set POCKETCAD_JAVA_HOME to a full JDK")
  endif()
  if(APPLE)
    set(JNI_OS darwin)
  else()
    set(JNI_OS linux)
    target_link_options(pocketcad_kernel PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
  endif()
  target_include_directories(
    pocketcad_kernel PRIVATE ${POCKETCAD_JAVA_HOME}/include ${POCKETCAD_JAVA_HOME}/include/${JNI_OS}
  )
  set_target_properties(
    pocketcad_kernel PROPERTIES LIBRARY_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/lib
  )
endif()
