package io.github.rude56.poemstatus;

import androidx.annotation.NonNull;

import io.github.libxposed.api.XposedModule;

public final class ModuleMain extends XposedModule {
    private boolean systemUiProcess;

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        systemUiProcess = FeatureAudit.SCOPE_PACKAGE.equals(param.getProcessName());
        if (!systemUiProcess) return;
        Log.setRuntimeInfo("module=" + BuildConfig.VERSION_NAME + "/" + BuildConfig.VERSION_CODE
                + " api=" + getApiVersion() + " framework=" + getFrameworkName() + " " + getFrameworkVersion());
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (systemUiProcess && FeatureAudit.SCOPE_PACKAGE.equals(pkg)) {
            SystemUiController.install(this, param.getClassLoader());
        }
    }

}
