# kotlinx.serialization i Room mają własne reguły w swoich bibliotekach.
-dontobfuscate

# Reguły WorkManagera i Glance zachowują same klasy, a R8 usuwa z nich konstruktory używane tylko przez refleksję.
# Bez nich wydanie zamyka się przy starcie, a przyciski widżetów nie działają. Pilnuje tego scripts/check-release.sh.
-keepclassmembers class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class * extends androidx.work.InputMerger { <init>(); }
-keepclassmembers class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# Tę klasę tworzy Shizuku w osobnym procesie, po nazwie.
-keep class io.github.jack4b.leelboxpilot.PhoneShellService { <init>(); }
