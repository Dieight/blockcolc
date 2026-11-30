// Probe the optional pack's actual Mesa GL context before paying for JVM startup.
#include <jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static void *open_pack_lib(const char *dir, const char *name) {
    char path[4096];
    int size = snprintf(path, sizeof(path), "%s/%s", dir, name);
    return size > 0 && (size_t)size < sizeof(path) ? dlopen(path, RTLD_NOW | RTLD_LOCAL) : NULL;
}

static int compute_test(__eglMustCastToProperFunctionPointerType (*proc)(const char *)) {
#define GL_ENTRY(name) __typeof__(&name) f_##name = (__typeof__(&name))proc(#name); if (!f_##name) return 0
    GL_ENTRY(glCreateShader);
    GL_ENTRY(glShaderSource);
    GL_ENTRY(glCompileShader);
    GL_ENTRY(glGetShaderiv);
    GL_ENTRY(glCreateProgram);
    GL_ENTRY(glAttachShader);
    GL_ENTRY(glLinkProgram);
    GL_ENTRY(glGetProgramiv);
    GL_ENTRY(glUseProgram);
    GL_ENTRY(glGenBuffers);
    GL_ENTRY(glBindBuffer);
    GL_ENTRY(glBufferData);
    GL_ENTRY(glBindBufferBase);
    GL_ENTRY(glDispatchCompute);
    GL_ENTRY(glMemoryBarrier);
    GL_ENTRY(glMapBufferRange);
    GL_ENTRY(glUnmapBuffer);
    GL_ENTRY(glDeleteBuffers);
    GL_ENTRY(glDeleteProgram);
    GL_ENTRY(glDeleteShader);
#undef GL_ENTRY
    const GLchar *source = "#version 430 core\nlayout(local_size_x=1) in;"
        "layout(std430,binding=0) buffer Result { uint value; }; void main(){value=73u;}";
    GLuint shader = f_glCreateShader(GL_COMPUTE_SHADER), program = 0, buffer = 0;
    GLint passed = 0;
    if (!shader) return 0;
    f_glShaderSource(shader, 1, &source, NULL);
    f_glCompileShader(shader);
    f_glGetShaderiv(shader, GL_COMPILE_STATUS, &passed);
    if (passed) {
        program = f_glCreateProgram();
        f_glAttachShader(program, shader);
        f_glLinkProgram(program);
        f_glGetProgramiv(program, GL_LINK_STATUS, &passed);
    }
    if (passed) {
        GLuint initial = 0;
        f_glGenBuffers(1, &buffer);
        f_glBindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
        f_glBufferData(GL_SHADER_STORAGE_BUFFER, sizeof(initial), &initial, GL_DYNAMIC_READ);
        f_glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, buffer);
        f_glUseProgram(program);
        f_glDispatchCompute(1, 1, 1);
        f_glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
        const GLuint *value = f_glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, sizeof(initial), GL_MAP_READ_BIT);
        passed = value && *value == 73;
        if (value) f_glUnmapBuffer(GL_SHADER_STORAGE_BUFFER);
        f_glDeleteBuffers(1, &buffer);
    }
    if (program) f_glDeleteProgram(program);
    f_glDeleteShader(shader);
    return passed != 0;
}

JNIEXPORT jstring JNICALL
Java_com_blockcolc_iris_android_IrisRenderService_probeGraphics(JNIEnv *env, jclass clazz, jstring directory) {
    (void)clazz;
    char result[256] = "Mesa EGL library unavailable";
    const char *dir = (*env)->GetStringUTFChars(env, directory, NULL);
    if (!dir) return NULL;
    // Kopper uses the launcher's selected Vulkan loader on Android. Use the
    // same upstream entry point as its GLFW bridge so both see the same driver.
    void *launcher = open_pack_lib(dir, "libpojavexec.so");
    void (*load_vulkan)(void) = launcher ? (void (*)(void))dlsym(launcher, "load_vulkan") : NULL;
    if (load_vulkan) load_vulkan();
    setenv("MESA_ANDROID_NO_KMS_SWRAST","1",1);
    void *egl = open_pack_lib(dir, "libEGL_mesa.so");
    if (!egl) goto done;
#define EGL_ENTRY(name) __typeof__(&name) f_##name = (__typeof__(&name))dlsym(egl,#name); if (!f_##name) goto done
    EGL_ENTRY(eglGetDisplay);
    EGL_ENTRY(eglInitialize);
    EGL_ENTRY(eglChooseConfig);
    EGL_ENTRY(eglBindAPI);
    EGL_ENTRY(eglCreateContext);
    EGL_ENTRY(eglCreatePbufferSurface);
    EGL_ENTRY(eglMakeCurrent);
    EGL_ENTRY(eglDestroyContext);
    EGL_ENTRY(eglDestroySurface);
    EGL_ENTRY(eglTerminate);
    EGL_ENTRY(eglGetProcAddress);
    EGL_ENTRY(eglGetError);
#undef EGL_ENTRY
    EGLDisplay display = f_eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display==EGL_NO_DISPLAY || !f_eglInitialize(display,NULL,NULL)) {
        snprintf(result,sizeof(result),"Mesa EGL display unavailable (0x%x)",f_eglGetError());
        goto done;
    }
    EGLContext context=EGL_NO_CONTEXT;
    EGLSurface surface=EGL_NO_SURFACE;
    const EGLint config_attrs[]={EGL_RENDERABLE_TYPE,EGL_OPENGL_BIT,EGL_SURFACE_TYPE,EGL_PBUFFER_BIT|EGL_WINDOW_BIT,
                                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_DEPTH_SIZE,24,EGL_NONE};
    const EGLint ctx_attrs[]={EGL_CONTEXT_MAJOR_VERSION_KHR,4,EGL_CONTEXT_MINOR_VERSION_KHR,3,EGL_NONE};
    const EGLint pb_attrs[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
    EGLConfig config;
    EGLint count=0;
    if (!f_eglBindAPI(EGL_OPENGL_API) || !f_eglChooseConfig(display,config_attrs,&config,1,&count) || count==0) {
        snprintf(result,sizeof(result),"no desktop OpenGL window configuration (0x%x)",f_eglGetError());
        goto close_display;
    }
    context=f_eglCreateContext(display,config,EGL_NO_CONTEXT,ctx_attrs);
    surface=f_eglCreatePbufferSurface(display,config,pb_attrs);
    if(context==EGL_NO_CONTEXT || surface==EGL_NO_SURFACE || !f_eglMakeCurrent(display,surface,surface,context)) {
        snprintf(result,sizeof(result),"driver could not create a GL 4.3 context (0x%x)",f_eglGetError());
        goto close_display;
    }
    __typeof__(&glGetString) get_string=(__typeof__(&glGetString))f_eglGetProcAddress("glGetString");
    const char *version=get_string?(const char *)get_string(GL_VERSION):NULL;
    const char *renderer=get_string?(const char *)get_string(GL_RENDERER):NULL;
    int major=0,minor=0;
    if (!version || sscanf(version,"%d.%d",&major,&minor)!=2 || major<4 || (major==4 && minor<3))
        snprintf(result,sizeof(result),"desktop OpenGL 4.3 required; driver %.64s",version?version:"unknown");
    else if (!compute_test(f_eglGetProcAddress))
        snprintf(result,sizeof(result),"compute shader verification failed on %.100s",renderer?renderer:"unknown GPU");
    else snprintf(result,sizeof(result),"OK %.120s / %.96s",renderer?renderer:"Mesa",version);
    f_eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
close_display:
    if(surface!=EGL_NO_SURFACE) f_eglDestroySurface(display,surface);
    if(context!=EGL_NO_CONTEXT) f_eglDestroyContext(display,context);
    f_eglTerminate(display);
done:
    if(egl) dlclose(egl);
    if(launcher) dlclose(launcher);
    (*env)->ReleaseStringUTFChars(env,directory,dir);
    return (*env)->NewStringUTF(env,result);
}
