# Amazon Appstore SDK (plain jar, ships no consumer rules). Its ResponseReceiver/services are
# instantiated by the Appstore via reflection and its model classes are parsed from JSON.
-dontwarn com.amazon.**
-keep class com.amazon.** { *; }
-keepattributes *Annotation*
