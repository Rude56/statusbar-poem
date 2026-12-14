package io.github.rude56.poemstatus;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import io.github.libxposed.api.error.XposedFrameworkError;

import java.lang.reflect.Executable;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class StatusBarWindowHooks implements StatusBarWindows.Views<View> {
    private final Handler main;
    StatusBarWindowHooks(Handler main) { this.main = main; }

    boolean install(ModuleMain module, ClassLoader loader, BiConsumer<StatusBarWindows.Match,View> bind,
                    Runnable unbound, Runnable exhausted) {
        return install(module, loader, StatusBarWindows.CANDIDATES, bind, unbound, exhausted);
    }

    boolean install(ModuleMain module, ClassLoader loader, java.util.List<String> candidates,
                    BiConsumer<StatusBarWindows.Match, View> bind, Runnable unbound, Runnable exhausted) {
        var windows = new StatusBarWindows<>(View.class, this, bind, unbound, exhausted);
        return windows.install(loader, candidates, (member, observer) -> after(module, member, observer));
    }

    private Runnable after(ModuleMain module, Executable member, Consumer<Object> observed) {
        try {
            var handle = module.hook(member).intercept(chain -> {
                Object result = chain.proceed();
                Object view = chain.getThisObject();
                if (Looper.myLooper() == main.getLooper()) observed.accept(view);
                else main.post(() -> observed.accept(view));
                return result;
            });
            return () -> {
                try { handle.unhook(); }
                catch (XposedFrameworkError failure) { throw new IllegalStateException(failure); }
            };
        } catch (XposedFrameworkError failure) { throw new IllegalStateException(failure); }
    }

    @Override public Consumer<View> listen(View view, Consumer<View> enter, Consumer<View> leave) {
        var listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { enter.accept(v); }
            @Override public void onViewDetachedFromWindow(View v) { leave.accept(v); }
        };
        view.addOnAttachStateChangeListener(listener);
        return v -> v.removeOnAttachStateChangeListener(listener);
    }

    @Override public boolean attached(View view) { return view.isAttachedToWindow(); }
}
