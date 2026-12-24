cmake_minimum_required(VERSION 3.20)

add_library(PhoneCamSource SHARED
  DllMain.cpp
  MediaSource.cpp
  MediaStream.cpp
  FrameServer.cpp
  PhoneCamSource.def
)
set_target_properties(PhoneCamSource PROPERTIES PREFIX "")
target_compile_features(PhoneCamSource PRIVATE cxx_std_17)
target_compile_definitions(PhoneCamSource PRIVATE
  _WIN32_WINNT=0x0A00
  WINVER=0x0A00
  NTDDI_VERSION=0x0A00000B
  UNICODE
  _UNICODE
  WIN32_LEAN_AND_MEAN
)
if(MSVC)
  target_link_libraries(PhoneCamSource PRIVATE
    mf.lib mfplat.lib mfuuid.lib ksuser.lib ole32.lib advapi32.lib
  )
else()
  if(NOT PHONECAM_WINDOWS_SDK_SHIM OR NOT PHONECAM_WINDOWS_SDK_LIB_DIR)
    message(FATAL_ERROR "Cross-building requires PHONECAM_WINDOWS_SDK_SHIM and PHONECAM_WINDOWS_SDK_LIB_DIR")
  endif()
  target_include_directories(PhoneCamSource PRIVATE "${PHONECAM_WINDOWS_SDK_SHIM}")
  target_compile_options(PhoneCamSource PRIVATE
    -Wall -Wextra -Werror -fms-extensions
    -Wno-unused-parameter -Wno-pragma-pack -Wno-extern-c-compat
    -Wno-nonportable-include-path -Wno-ignored-attributes
    -Wno-microsoft-exception-spec
    -Wno-delete-non-abstract-non-virtual-dtor
  )
  target_compile_definitions(PhoneCamSource PRIVATE "_Interlocked_operand_=")
  target_link_libraries(PhoneCamSource PRIVATE
    mf mfplat mfuuid ksuser ole32 advapi32 uuid
  )
endif()

add_executable(PhoneCamVirtualCameraHost WIN32
  PhoneCamVirtualCameraHost.cpp
)
target_compile_features(PhoneCamVirtualCameraHost PRIVATE cxx_std_17)
target_compile_definitions(PhoneCamVirtualCameraHost PRIVATE
  _WIN32_WINNT=0x0A00
  WINVER=0x0A00
  NTDDI_VERSION=0x0A00000B
  UNICODE
  _UNICODE
  WIN32_LEAN_AND_MEAN
)
if(MSVC)
  target_link_libraries(PhoneCamVirtualCameraHost PRIVATE
    mf.lib mfplat.lib mfuuid.lib mfsensorgroup.lib ole32.lib shell32.lib
  )
else()
  target_include_directories(PhoneCamVirtualCameraHost PRIVATE "${PHONECAM_WINDOWS_SDK_SHIM}")
  target_compile_options(PhoneCamVirtualCameraHost PRIVATE
    -Wall -Wextra -Werror -fms-extensions
    -Wno-unused-parameter -Wno-pragma-pack -Wno-extern-c-compat
    -Wno-nonportable-include-path -Wno-ignored-attributes
    -Wno-microsoft-exception-spec
    -Wno-delete-non-abstract-non-virtual-dtor
  )
  target_compile_definitions(PhoneCamVirtualCameraHost PRIVATE "_Interlocked_operand_=")
  target_link_libraries(PhoneCamVirtualCameraHost PRIVATE
    mf mfplat mfuuid "${PHONECAM_WINDOWS_SDK_LIB_DIR}/mfsensorgroup.lib"
    ole32 shell32 uuid
  )
  target_link_options(PhoneCamVirtualCameraHost PRIVATE -municode)
endif()

install(TARGETS PhoneCamSource PhoneCamVirtualCameraHost
  RUNTIME DESTINATION "${CMAKE_INSTALL_PREFIX}"
  LIBRARY DESTINATION "${CMAKE_INSTALL_PREFIX}"
  COMPONENT Runtime
)
