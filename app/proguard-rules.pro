# 不混淆。开源项目混淆没有保护意义，反而让日志与堆栈难读；
# 这个模块大量靠反射按类名/方法名找状态栏窗口，混淆还容易踩 -keep 漏配的坑。
# 压缩与裁剪照旧（minifyEnabled 仍为 true），只放弃改名。
-dontobfuscate

# java_init.list names the framework entry; keep its name and lifecycle callbacks.
-keep,allowoptimization public class io.github.rude56.poemstatus.ModuleMain {
    public <init>();
    public void onModuleLoaded(...);
    public void onPackageReady(...);
}
-dontwarn io.github.libxposed.**

# 以下类由系统或反射按名访问（Provider、Activity、JSON 结构）。
-keep class io.github.rude56.poemstatus.ConfigProvider { *; }
-keep class io.github.rude56.poemstatus.MainActivity { *; }

-keep class io.github.rude56.poemstatus.PoemItem { *; }
-keep class io.github.rude56.poemstatus.PoemConfig { *; }
-keep class io.github.rude56.poemstatus.HoleRects { *; }
-keep class io.github.rude56.poemstatus.HoleRects$Hole { *; }

# 保留行号：SystemUI 侧堆栈是唯一现场。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
