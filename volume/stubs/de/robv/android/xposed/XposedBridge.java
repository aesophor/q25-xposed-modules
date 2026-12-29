package de.robv.android.xposed;
public final class XposedBridge {
    public static void log(String text) {}
    public static void log(Throwable t) {}
    public static java.util.Set<Object> hookAllConstructors(Class<?> clazz, XC_MethodHook callback) { return null; }
    public static java.util.Set<Object> hookAllMethods(Class<?> clazz, String methodName, XC_MethodHook callback) { return null; }
    public static XC_MethodHook.Unhook hookMethod(java.lang.reflect.Member hookMethod, XC_MethodHook callback) { return null; }
}
