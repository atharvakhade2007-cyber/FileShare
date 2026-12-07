# Ktor is reflection-heavy: keep its runtime pieces so the embedded server works shrunk.
-keep class io.ktor.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keepclassmembers class io.ktor.** { volatile <fields>; }
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions

-dontwarn org.slf4j.**
-dontwarn io.ktor.**
-dontwarn kotlinx.**
