# Keep every model class we (de)serialize with org.json / manual reflection.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keep class com.cypher.nexflock.** { *; }
