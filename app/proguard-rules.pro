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
