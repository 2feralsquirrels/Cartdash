# Minification is disabled by default. If you enable it, keep the USB serial drivers,
# which are instantiated reflectively by the prober.
-keep class com.hoho.android.usbserial.driver.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
