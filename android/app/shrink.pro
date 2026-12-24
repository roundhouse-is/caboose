# What R8 may not take out or change in a release build. Each rule says why it is needed.
# The libraries bring their own rules for what they look up: Room, WorkManager, CameraX, serialization, OkHttp.

# This is open source, so there is nothing to hide, and a crash report stays readable.
-dontobfuscate

# Rhino makes its interpreter by name: Context.createInterpreter.
-keep class org.mozilla.javascript.Interpreter { <init>(); }

# Rhino finds its regular expressions through a ServiceLoader that R8 cannot follow: ScriptRuntime.loadOneServiceImplementation.
-keep class org.mozilla.javascript.regexp.RegExpLoaderImpl { <init>(); }

# Rhino can turn a Java bean into JSON with java.beans, which Android does not have. No script here ever gets a Java object.
-dontwarn java.beans.**

# The speech runtime reads its settings and results by name from native code, and its package brings no rules.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ML Kit sets itself up by making every component registrar named in the manifest by reflection (ComponentDiscovery), and nothing refers to their constructors.
# The library's own rule keeps these classes but not their constructors, and R8 in full mode takes the constructor out: "Invalid component registrar", and Google's document scanner never starts.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# JNA finds its own classes and the fields of its structures by name from native code, and its package brings no rules. The generated calls of
# the line to a computer are such structures, functions and callbacks. Both are left out as long as nothing calls the line.
-dontwarn java.awt.**
-keep,allowshrinking class com.sun.jna.** { *; }
-if class app.caboose.computer.line.PhoneLine
-keep class com.sun.jna.** { *; }
-if class app.caboose.computer.line.PhoneLine
-keep class app.caboose.computer.line.** { *; }
