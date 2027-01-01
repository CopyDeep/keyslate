# KeySlate Release R8 / ProGuard rules
# Keep exported manifest components and automation RPC entrypoints intact.

-keep class com.copydeep.keyslate.CanvasActivity { *; }
-keep class com.copydeep.keyslate.RotationRecreateActivity { *; }
-keep class com.copydeep.keyslate.automation.KeySlateTestProvider { *; }

# Preserve enum value names / entries used by protocol codecs and automation schema discovery.
-keepclassmembers enum com.copydeep.keyslate.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep resource ID entry names stable for UIAutomator and external automation harnesses.
-keepclassmembers class com.copydeep.keyslate.R$id {
    public static final int *;
}
