//
// Created by mio on 2024/8/20.
//

#ifndef WCL_VIRGL_H
#define WCL_VIRGL_H

#define RENDERER_VIRGL 3

void* virglGetCurrentContext();
void loadSymbolsVirGL();
int virglInit();
void virglSwapBuffers();
void virglMakeCurrent(void* window);
void* virglCreateContext(void* contextSrc);
void virglSwapInterval(int interval);

#endif //WCL_VIRGL_H
