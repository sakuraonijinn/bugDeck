# BugDeck release rules. The core relies on field names that match JSON keys
# read via org.json and on reflection-free data holders; keep app classes whole
# unless a future pass proves otherwise. This file exists so minifyEnabled
# release builds have an explicit, committed rules source.
-keep class com.bugtraqapps.bugdeck.** { *; }
-keep class org.json.** { *; }
-dontwarn org.json.**
