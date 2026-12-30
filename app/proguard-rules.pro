# FlyInput IME keep rules
-keep class ai.flyinput.keyboard.** { *; }
-keepclassmembers class * extends android.inputmethodservice.InputMethodService { *; }
-dontwarn org.jetbrains.annotations.**
