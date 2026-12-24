// ============================================================================
// Logger.h — Simple thread-safe logging utility
// ============================================================================
#pragma once
#include <windows.h>
#include <stdio.h>

inline void Log(const char* fmt, ...)
{
    char buf[1024];
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf, sizeof(buf), fmt, args);
    va_end(args);

    OutputDebugStringA("[PhoneCam Link] ");
    OutputDebugStringA(buf);
    OutputDebugStringA("\n");
}
