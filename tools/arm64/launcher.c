/*
 * A `python3.15` command for Chaquopy's Android build of Python, which ships only
 * libpython3.15.so. Loads it globally (extension modules resolve the C API from it) and
 * runs Python's normal command line. Built inside the Termux container by
 * run-bionic-check.sh.
 */
#include <dlfcn.h>
#include <stdio.h>

int main(int argc, char **argv) {
    void *lib = dlopen("libpython3.15.so", RTLD_NOW | RTLD_GLOBAL);
    if (lib == NULL) {
        fprintf(stderr, "dlopen libpython3.15.so: %s\n", dlerror());
        return 127;
    }
    int (*py_main)(int, char **) = (int (*)(int, char **))dlsym(lib, "Py_BytesMain");
    if (py_main == NULL) {
        fprintf(stderr, "dlsym Py_BytesMain: %s\n", dlerror());
        return 127;
    }
    return py_main(argc, argv);
}
