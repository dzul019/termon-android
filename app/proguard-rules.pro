-allowaccessmodification
-keepattributes SourceFile,LineNumberTable

-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.service.quicksettings.TileService
-keep public class * extends android.appwidget.AppWidgetProvider
-keep public class * extends androidx.fragment.app.Fragment { public <init>(); }
-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class com.ilmi.termon.NativeBridge { *; }
-keep class com.ilmi.termon.ui.widget.** { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

-keep class rikka.shizuku.** { *; }
-keep class com.ilmi.termon.monitor.PopupUserService { *; }

-keep class com.ilmi.termon.core.ShellUserService { *; }
-keep class com.ilmi.termon.core.IShellUserService** { *; }
-keep class com.ilmi.termon.monitor.IPopupUserService** { *; }
-keep class com.ilmi.termon.BuildConfig {
    public static final java.lang.String EXPECTED_SIG_HASH;
}
