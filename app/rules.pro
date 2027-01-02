# The code is public, so names stay as they are: what fails can be read.
-dontobfuscate

# Both look for their own classes by name, such as the ciphers of a locked PDF.
-keep class com.tom_roush.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn com.gemalto.jp2.**
-dontwarn javax.naming.**
