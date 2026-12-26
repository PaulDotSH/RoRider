# ML Kit creates these by reflection. Its own rule keeps only the class names,
# and R8 in AGP 9 no longer reads that as keeping the constructors too.
# Without this, reading pictures fails in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }
