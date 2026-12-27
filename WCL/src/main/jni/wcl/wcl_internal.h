// libwcl 导出给其他原生模块的接口。
#ifndef WCL_INTERNAL_H
#define WCL_INTERNAL_H

#include "log.h"

/**
 * 游戏进程要退出时调用：非 0 退出码先回调 WclBridge.onExit，
 * 然后通过安卓的 System.exit 结束进程。不返回。
 */
_Noreturn void nominal_exit(int code);

#endif // WCL_INTERNAL_H
