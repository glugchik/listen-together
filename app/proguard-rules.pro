# Правила для kotlinx.serialization и OkHttp поставляются вместе с библиотеками.

# NewPipeExtractor и Rhino (выполняет JavaScript YouTube для расшифровки ссылок) используют рефлексию.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
-dontwarn com.google.re2j.**

# Сканер QR из сервисов Google (ML Kit): его части находятся через рефлексию — не даём R8 их вырезать,
# иначе в release-сборке сканер падает при создании.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode.** { *; }
-dontwarn com.google.mlkit.**
