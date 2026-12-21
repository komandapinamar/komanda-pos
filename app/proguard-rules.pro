# Reglas de R8/ProGuard propias de Komanda POS.
#
# No agregar reglas de librerías: Retrofit, Moshi (codegen), Room, Coroutines,
# Compose y Tink ya embenben sus consumer rules en los AARs, y Moshi codegen
# genera las reglas de cada adapter en build/intermediates/generated_proguard_file/.
# Solo documentar aca reglas quirurgicas para reflexion propia de la app.

# Tink (androidx.security.crypto) referencia anotaciones de errorprone que solo
# existen en compile-time: no estan en el runtime y es seguro ignorarlas.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi
