package com.magiii.televipnext.xposed;

import com.magiii.televipnext.base.BaseMethodHook;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/**
 * Modern Xposed backend (libxposed API 101/102). Must never reference de.robv.android.xposed.
 */
public final class ModernXposedBackend implements XposedCompat.Backend {

    private final XposedInterface xposed;

    public ModernXposedBackend(XposedInterface xposed) {
        this.xposed = xposed;
    }

    @Override
    public void hookMethod(Method method, BaseMethodHook callback) {
        hookExecutable(method, callback);
    }

    @Override
    public void hookConstructor(Constructor<?> constructor, BaseMethodHook callback) {
        hookExecutable(constructor, callback);
    }

    @Override
    public Object newInstanceSpecial(Constructor<?> superCtor, Class<?> subClass, Object... args) throws Throwable {
        return xposed.getInvoker(superCtor).newInstanceSpecial(subClass, args != null ? args : new Object[0]);
    }

    private void hookExecutable(Executable target, BaseMethodHook callback) {
        xposed.hook(target).intercept(chain -> {
            Object[] args = chain.getArgs().toArray();
            BaseMethodHook.MethodHookParam param = new BaseMethodHook.MethodHookParam(
                    chain.getExecutable(),
                    chain.getThisObject(),
                    args
            );

            callback.invokeBefore(param);
            if (param.isReturnEarly()) {
                if (param.hasThrowable()) {
                    throw param.getThrowable();
                }
                return param.getResult();
            }

            try {
                Object result = chain.proceed(param.args);
                param.setResultInternal(result);
            } catch (Throwable t) {
                param.setThrowableInternal(t);
            }

            param.clearReturnEarly();
            callback.invokeAfter(param);

            if (param.hasThrowable()) {
                throw param.getThrowable();
            }
            return param.getResult();
        });
    }

    @Override
    public void log(int priority, String tag, String msg) {
        xposed.log(priority, tag, msg);
    }

    @Override
    public void log(int priority, String tag, String msg, Throwable tr) {
        xposed.log(priority, tag, msg, tr);
    }

    @Override
    public String getFrameworkSummary() {
        String name = "";
        String ver = "";
        long verCode = 0L;
        int api = 0;
        try { name = xposed.getFrameworkName(); } catch (Throwable ignored) {}
        try { ver = xposed.getFrameworkVersion(); } catch (Throwable ignored) {}
        try { verCode = xposed.getFrameworkVersionCode(); } catch (Throwable ignored) {}
        try { api = xposed.getApiVersion(); } catch (Throwable ignored) {}
        String implClass = xposed != null ? xposed.getClass().getName() : "";
        return XposedCompat.formatModernFrameworkSummary(name, ver, verCode, api, implClass);
    }
}
