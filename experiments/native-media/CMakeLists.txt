cmake_minimum_required(VERSION 3.24)
project(ExtendMedia LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
if(MSVC)
  add_compile_options(/W4 /permissive- /utf-8 /EHsc)
endif()

enable_testing()
add_executable(media-tests tests.cpp)
add_test(NAME contracts COMMAND media-tests)

if(WIN32)
  if(NOT CMAKE_SIZEOF_VOID_P EQUAL 8 OR NOT MSVC)
    message(FATAL_ERROR "Use MSVC x64")
  endif()
  set(CMAKE_RUNTIME_OUTPUT_DIRECTORY_RELEASE "${CMAKE_BINARY_DIR}/Release")
  set(sdk "${CMAKE_CURRENT_SOURCE_DIR}/../../.cache/media-sdk")
  set(rtc "${sdk}/libdatachannel-v0.25.0-windows-x64")
  if(NOT EXISTS "${sdk}/nvEncodeAPI.h" OR NOT EXISTS "${rtc}/bin/datachannel.dll")
    message(FATAL_ERROR "Run node experiments/native-media/prepare.cjs first")
  endif()
  add_compile_definitions(NOMINMAX WIN32_LEAN_AND_MEAN UNICODE _UNICODE _WIN32_WINNT=0x0A00)
  # Bake the two small shaders into the executables. No runtime compiler or shader files.
  find_program(FXC fxc REQUIRED)
  foreach(stage IN ITEMS vs ps)
    if(stage STREQUAL "vs")
      set(entry vertex)
    else()
      set(entry pixel)
    endif()
    set(header "${CMAKE_CURRENT_BINARY_DIR}/cursor_${stage}.h")
    add_custom_command(OUTPUT "${header}"
      COMMAND "${FXC}" /nologo /O3 /T ${stage}_5_0 /E ${entry} /Vn cursor_${stage} /Fh "${header}"
        "${CMAKE_CURRENT_SOURCE_DIR}/cursor.hlsl"
      DEPENDS cursor.hlsl VERBATIM)
    list(APPEND cursor_headers "${header}")
  endforeach()
  add_custom_target(cursor-shaders DEPENDS ${cursor_headers})
  # Localized MSVC /showIncludes can leave Ninja without header dependencies.
  # Keep the worker, its tests and benchmark in sync even in that configuration.
  if(CMAKE_GENERATOR MATCHES "Ninja")
    set(media_headers contracts.hpp graphics.hpp cursor.hpp desktop.hpp encoder.hpp
        network.hpp pattern.hpp peer.hpp pipe.hpp stats.hpp timing.hpp)
    list(TRANSFORM media_headers PREPEND "${CMAKE_CURRENT_SOURCE_DIR}/")
    set_property(SOURCE main.cpp pacing-bench.cpp cursor-test.cpp
                 APPEND PROPERTY OBJECT_DEPENDS "${media_headers};${cursor_headers}")
    set_property(SOURCE tests.cpp gpu-test.cpp nvenc-test.cpp rtp-test.cpp
                 APPEND PROPERTY OBJECT_DEPENDS "${media_headers}")
  endif()
  add_executable(extend-media main.cpp)
  add_dependencies(extend-media cursor-shaders)
  target_include_directories(extend-media PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
  target_include_directories(extend-media SYSTEM PRIVATE "${sdk}" "${rtc}/include")
  target_link_libraries(extend-media PRIVATE dxgi d3d11 iphlpapi ws2_32 psapi "${rtc}/lib/datachannel.lib")
  add_custom_command(TARGET extend-media POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different
    "${rtc}/bin/datachannel.dll" "$<TARGET_FILE_DIR:extend-media>")
  add_executable(cursor-test cursor-test.cpp)
  add_dependencies(cursor-test cursor-shaders)
  target_include_directories(cursor-test PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
  target_link_libraries(cursor-test PRIVATE d3d11 dxgi)
  add_test(NAME gpu-cursor COMMAND cursor-test)
  set_tests_properties(gpu-cursor PROPERTIES SKIP_RETURN_CODE 77)
  add_executable(gpu-test gpu-test.cpp)
  target_link_libraries(gpu-test PRIVATE d3d11 dxgi)
  add_test(NAME gpu-colors-and-rotation COMMAND gpu-test)
  set_tests_properties(gpu-colors-and-rotation PROPERTIES SKIP_RETURN_CODE 77)
  # Explicit opt-in. Measures cadence on synthetic textures while querying display topology.
  add_executable(pacing-bench EXCLUDE_FROM_ALL pacing-bench.cpp)
  add_dependencies(pacing-bench cursor-shaders)
  target_include_directories(pacing-bench PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
  target_include_directories(pacing-bench SYSTEM PRIVATE "${sdk}")
  target_link_libraries(pacing-bench PRIVATE d3d11 dxgi)
  add_executable(nvenc-test nvenc-test.cpp)
  target_include_directories(nvenc-test SYSTEM PRIVATE "${sdk}")
  target_link_libraries(nvenc-test PRIVATE d3d11 dxgi)
  add_test(NAME nvenc-annex-b COMMAND nvenc-test)
  set_tests_properties(nvenc-annex-b PROPERTIES SKIP_RETURN_CODE 77 TIMEOUT 30)
  add_executable(media-resources resources.cpp)
  target_link_libraries(media-resources PRIVATE psapi)
  set(csc "$ENV{SystemRoot}/Microsoft.NET/Framework64/v4.0.30319/csc.exe")
  file(TO_NATIVE_PATH "${CMAKE_BINARY_DIR}/Release/media-panel.exe" panel_binary)
  file(TO_NATIVE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/Panel.cs" panel_source)
  file(TO_NATIVE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/windows/SessionMessages.cs" session_source)
  add_custom_command(OUTPUT "${CMAKE_BINARY_DIR}/Release/media-panel.exe"
    COMMAND ${CMAKE_COMMAND} -E make_directory "${CMAKE_BINARY_DIR}/Release"
    COMMAND "${csc}" /nologo /target:exe /platform:x64 /optimize+ /codepage:65001
      /r:System.Drawing.dll /r:System.Windows.Forms.dll
      "/out:${panel_binary}" "${panel_source}" "${session_source}"
    DEPENDS Panel.cs windows/SessionMessages.cs VERBATIM)
  add_custom_target(media-panel ALL DEPENDS "${CMAKE_BINARY_DIR}/Release/media-panel.exe")
  set(fx "$ENV{SystemRoot}/Microsoft.NET/Framework64/v4.0.30319")
  set(window_dir "${CMAKE_CURRENT_SOURCE_DIR}/windows")
  set(window_binary "${CMAKE_BINARY_DIR}/Release/Extend.exe")
  add_custom_command(OUTPUT "${window_binary}"
    COMMAND ${CMAKE_COMMAND} -E make_directory "${CMAKE_BINARY_DIR}/Release"
    COMMAND "${csc}" /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001
      "/lib:${fx}/WPF" /r:WindowsBase.dll /r:PresentationFramework.dll /r:PresentationCore.dll
      /r:System.Xaml.dll /r:System.Web.Extensions.dll
      "/win32icon:${CMAKE_CURRENT_SOURCE_DIR}/../../scripts/extend.ico"
      "/resource:Main.xaml,Main.xaml" "/out:${window_binary}" Desktop.cs Metrics.cs Backend.cs SessionMessages.cs
    WORKING_DIRECTORY "${window_dir}"
    DEPENDS windows/Desktop.cs windows/Metrics.cs windows/Backend.cs windows/SessionMessages.cs windows/Main.xaml ../../scripts/extend.ico
    VERBATIM)
  add_custom_target(native-window ALL DEPENDS "${window_binary}")
  add_executable(rtp-test rtp-test.cpp)
  target_include_directories(rtp-test SYSTEM PRIVATE "${sdk}" "${rtc}/include")
  target_link_libraries(rtp-test PRIVATE d3d11 dxgi "${rtc}/lib/datachannel.lib")
  add_dependencies(rtp-test extend-media)
  add_test(NAME nvenc-rtp-roundtrip COMMAND rtp-test)
  set_tests_properties(nvenc-rtp-roundtrip PROPERTIES SKIP_RETURN_CODE 77 TIMEOUT 30)
endif()
