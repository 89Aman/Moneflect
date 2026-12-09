# Moneflect ProGuard / R8 rules
# Keep SQLCipher native bindings
-keep class net.zetetic.** { *; }
-keep class net.sqlcipher.** { *; }
