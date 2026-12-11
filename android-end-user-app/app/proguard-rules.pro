# R8 rules for the release build (isMinifyEnabled = true).
#
# The app's own code uses no reflection or serialization, so it needs no -keep rules; LiteRT (TFLite)
# ships its own consumer rules. ML Kit needs the one fix below.

# ML Kit discovers its components through Firebase's ComponentDiscovery, which instantiates each
# registrar named in the manifest reflectively via its no-arg constructor. ML Kit's consumer rules
# keep the classes but (under R8 full mode, the AGP 9 default) not their constructors, so the
# registrars fail to load and TextRecognition.getClient() crashes with an NPE inside PlateOCR.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

# Keep line numbers so Play Console crash traces stay readable (deobfuscated via the mapping file
# bundled in the AAB), but hide the original source file names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
