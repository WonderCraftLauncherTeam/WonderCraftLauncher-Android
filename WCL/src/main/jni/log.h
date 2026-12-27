// log.h — 原生层日志宏。输出走 stdout，经 wcl_core.c 的日志管道进入启动器。
#ifndef WCL_LOG_H
#define WCL_LOG_H

#define WCL_TRACE(x...) do { \
    printf("[WCL trace] %s:%d\n", __FILE__, __LINE__); \
    printf(x); \
    printf("\n"); \
    } while (0)

#define WCL_LOG(x...) do { \
    printf(x); \
    printf("\n"); \
    } while (0)

#endif // WCL_LOG_H
