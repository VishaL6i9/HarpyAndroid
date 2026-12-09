cmake_minimum_required(VERSION 3.22.1)
project(harpy_native)

# Set C++ standard
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(HARPY_CORE_SOURCES
    arp_operations.cpp
    network_scan.cpp
    dns_handler.cpp
    dhcp_spoofing.cpp
    ios_dhcp_void.cpp
    icmp_redirect.cpp
    tcp_rst_spoof.cpp
)

if(WIN32)
    add_executable(harpy_windows
        root_helper_main.cpp
        platform/win_pcap_wrapper.cpp
        ${HARPY_CORE_SOURCES}
    )

    set_target_properties(harpy_windows PROPERTIES
        OUTPUT_NAME "harpy"
    )

    target_include_directories(harpy_windows PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_link_libraries(harpy_windows PRIVATE ws2_32 iphlpapi)

    if(MSVC)
        target_compile_definitions(harpy_windows PRIVATE _CRT_SECURE_NO_WARNINGS _WINSOCK_DEPRECATED_NO_WARNINGS)
        target_compile_options(harpy_windows PRIVATE /W3 /O2 /EHsc)
    else()
        target_compile_options(harpy_windows PRIVATE -Wall -Wextra -O3)
    endif()

    message(STATUS "harpy_windows configuration:")
    message(STATUS "  Target: harpy.exe (Windows 11)")
    message(STATUS "  C++ Standard: ${CMAKE_CXX_STANDARD}")
else()
    # Add the native JNI library
    add_library(harpy_native SHARED
        harpy_native.cpp
        ${HARPY_CORE_SOURCES}
    )

    # Add the standalone root helper binary
    # We name it libharpy_root_helper.so so Android packages it in the lib/ folder
    # but we build it as an EXECUTABLE so it has a main() and can be run via su
    add_executable(harpy_root_helper
        root_helper_main.cpp
        ${HARPY_CORE_SOURCES}
    )

    # Force the name to follow Android library naming conventions for packaging
    set_target_properties(harpy_root_helper PROPERTIES 
        OUTPUT_NAME "harpy_root_helper"
        PREFIX "lib"
        SUFFIX ".so"
    )

    # Include directories
    target_include_directories(harpy_native PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_include_directories(harpy_root_helper PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

    # Link libraries
    target_link_libraries(harpy_native log)
    target_link_libraries(harpy_root_helper log)

    # Set compiler flags for optimization
    target_compile_options(harpy_native PRIVATE -Wall -Wextra -O3 -fPIC)
    target_compile_options(harpy_root_helper PRIVATE -Wall -Wextra -O3 -fPIC)

    message(STATUS "harpy_native configuration:")
    message(STATUS "  Android ABI: ${ANDROID_ABI}")
    message(STATUS "  C++ Standard: ${CMAKE_CXX_STANDARD}")
endif()
