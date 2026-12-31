# Strip ONLY the two diagnostic sinks in the prebuilt KuGou adapter.
# Do not suppress unrelated warning and crash reports.
-assumenosideeffects class com.musicone.source.kugou.Kg20Session {
    public void note$nwkg05(java.lang.String);
}
-assumenosideeffects class com.musicone.source.kugou.Kg19Directory {
    public void note(java.lang.String);
}
