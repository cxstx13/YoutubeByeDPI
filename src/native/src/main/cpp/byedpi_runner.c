#include <pthread.h>
#include <stdatomic.h>
#include <getopt.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <jni.h>
#include <android/log.h>

#define LOG_TAG "ByeDPI_Runner"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)


static _Thread_local int runner_thread;
static atomic_int g_byedpi_running;
static atomic_int ready;

int is_byedpi_thread(void) { return runner_thread; }
int byedpi_ready(void) { return atomic_load(&ready); }

#include <sys/eventfd.h>
#include <signal.h>
#include <errno.h>
#include "params.h"
#include "proxy.h"
#include "conev.h"
extern int parse_args(int argc,char **argv);
extern void clear_params(char *,char **);
extern int get_default_ttl(void);
static pthread_mutex_t gate = PTHREAD_MUTEX_INITIALIZER;
static int wakefd = -1;
static atomic_int stopping;
static struct params initial;
static int have_initial;
static int stop_event(struct poolhd *p, struct eval *val, int type) {
    (void)val; (void)type;
    p->brk = 1;
    return 0;
}
extern void __real_loop_event(struct poolhd *);
void __wrap_loop_event(struct poolhd *p) {
    int fd=eventfd(0,EFD_NONBLOCK | EFD_CLOEXEC);
    if(fd<0) return;
    if(!add_event(p,stop_event,fd,POLLIN)) {close(fd);return;}
    pthread_mutex_lock(&gate);
    wakefd=fd;
    int run_now=!atomic_load(&stopping);
    atomic_store(&ready,run_now);
    pthread_mutex_unlock(&gate);
    if(run_now) __real_loop_event(p);
    pthread_mutex_lock(&gate);
    atomic_store(&ready,0);
    wakefd=-1;
    pthread_mutex_unlock(&gate);
    // destroy_pool closes the eventfd and all sockets on the same thread.
}
static int stop_runner(void) {
    pthread_mutex_lock(&gate);
    atomic_store(&stopping,1);
    atomic_store(&ready,0);
    if(wakefd>=0) { uint64_t one=1; while(write(wakefd,&one,sizeof one)<0 && errno==EINTR) {} }
    pthread_mutex_unlock(&gate);
    for(int i=0;i<125 && atomic_load(&g_byedpi_running);i++) usleep(10000);
    return !atomic_load(&g_byedpi_running);
}
JNIEXPORT jboolean JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_stopEngine(JNIEnv *env,jclass cls) {
    return stop_runner() ? JNI_TRUE:JNI_FALSE;
}
static void run_profile(int argc,char **argv) {
    sigset_t blocked; sigemptyset(&blocked); sigaddset(&blocked,SIGPIPE);
    pthread_sigmask(SIG_BLOCK,&blocked,NULL);
    if(!have_initial) {initial=params; have_initial=1;}
    params=initial;
#ifdef __ANDROID__
    optreset=1;
#endif
    int ok=parse_args(argc,argv)==0;
    // Stop waiting for an unanswered ClientHello. Disable the timer
    // after the first response so buffering never kills an active stream.
    if (ok && !params.tls_timeout) {
        params.tls_timeout = 6500;
        params.tls_to_count_lim = 1;
        params.tls_to_bytes_lim = 1;
    }
    if(ok && !params.def_ttl) params.def_ttl=get_default_ttl();
    if(ok && params.def_ttl>0 && !params.daemonize && !params.pid_file &&
        params.laddr.sa.sa_family==AF_INET && ntohs(params.laddr.in.sin_port)==18080 &&
        ntohl(params.laddr.in.sin_addr.s_addr)==INADDR_LOOPBACK && !atomic_load(&stopping)) {
        int fd=listen_socket(&params.laddr);
        if(fd>=0) start_event_loop(fd);
    }
    clear_params(NULL,argv);
    free(params.need_free);
    params=initial;
}

JNIEXPORT jboolean JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_proxyReady(JNIEnv *env, jclass cls) {
    return byedpi_ready() ? JNI_TRUE : JNI_FALSE;
}

static void *byedpi_thread(void *arg) {
    char *args_copy = (char *)arg;
    runner_thread = 1;

    optind = 1;
#ifdef __GLIBC__
    optind = 0;
#endif

    char *argv[128];
    int argc = 0;
    argv[argc++] = "byedpi";
    argv[argc++] = "-i";
    argv[argc++] = "127.0.0.1";
    argv[argc++] = "-p";
    argv[argc++] = "18080";

    if (args_copy != NULL && args_copy[0] != '\0') {
        char *saveptr = NULL;
        char *tok = strtok_r(args_copy, " \t\r\n", &saveptr);
        while (tok != NULL && argc < 126) {
            argv[argc++] = tok;
            tok = strtok_r(NULL, " \t\r\n", &saveptr);
        }
    }
    argv[argc] = NULL;

    LOGI("starting ByeDPI SOCKS5 engine on 127.0.0.1:18080 with %d args", argc);
    run_profile(argc, argv);

    if (!atomic_load(&stopping)) LOGE("ByeDPI stopped unexpectedly");
    atomic_store(&ready, 0);
    atomic_store(&g_byedpi_running, 0);
    free(args_copy);
    return NULL;
}

__attribute__((visibility("default")))
JNIEXPORT void JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_initByeDPIWithArgs(
        JNIEnv *env, jclass clazz, jstring jargs) {
    (void)clazz;
    if (atomic_exchange(&g_byedpi_running, 1)) {
        LOGI("ByeDPI is already running");
        return;
    }

    atomic_store(&stopping,0);
    const char *utf = jargs ? (*env)->GetStringUTFChars(env, jargs, NULL) : NULL;
    char *args_copy = utf ? strdup(utf) : strdup("");
    if (utf) {
        (*env)->ReleaseStringUTFChars(env, jargs, utf);
    }

    pthread_t tid;
    if (!args_copy || pthread_create(&tid, NULL, byedpi_thread, args_copy) != 0) {
        atomic_store(&g_byedpi_running, 0);
        LOGE("pthread_create failed");
        free(args_copy);
        return;
    }
    pthread_detach(tid);
}

__attribute__((visibility("default")))
JNIEXPORT void JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_initByeDPI(JNIEnv *env, jclass clazz) {
    jstring def = (*env)->NewStringUTF(
        env,
        "-d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -r1+s -S -a1 -As -d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -S -a1"
    );
    Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_initByeDPIWithArgs(env, clazz, def);
    (*env)->DeleteLocalRef(env, def);
}

void __wrap_exit(int status) {
    (void)status;
    LOGE("ByeDPI called exit() — thread terminated instead of process");
    atomic_store(&ready, 0);
    atomic_store(&g_byedpi_running, 0);
    pthread_exit(NULL);
}
