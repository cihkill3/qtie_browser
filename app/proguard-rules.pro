# WebView'e JS köprüsü ile açılan sınıfların isimleri korunmalı.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# JNI (W21 C-1): libadblock_jni.so는 RegisterNatives 없이 "Java_com_orbit_browser_adblock_NativeAdblock_<이름>" 심볼로
# 연결된다. 클래스·메서드 이름이 바뀌면 UnsatisfiedLinkError로 광고 차단이 조용히 꺼진다.
# AGP 기본 규칙(proguard-android-optimize.txt의 native <methods> keep)이 이미 지켜 주지만, 기본 파일에 기대지 않게 여기에도 적는다.
-keep class com.orbit.browser.adblock.NativeAdblock {
    native <methods>;
}

# Küçük APK + hızlı ilk açılış
-repackageclasses
-allowaccessmodification
-optimizationpasses 3

# Uyarı gürültüsünü kes
-dontwarn org.jetbrains.annotations.**
