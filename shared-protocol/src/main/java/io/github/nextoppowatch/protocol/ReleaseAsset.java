package io.github.nextoppowatch.protocol;

public enum ReleaseAsset {
    MAGISK("Magisk 30.7", "topjohnwu/Magisk", "v30.7", "Magisk-v30.7.apk", 11613864,
            "e0d32d2123532860f97123d927b1bb86c4e08e6fd8a48bfc6b5bee0afae9ebd5"),
    VECTOR("Vector 2.2 (3080)", "JingMatrix/Vector", "v2.2", "Vector-v2.2-3080-Release.zip", 9316843,
            "9ee8323575d615f7b3f1076ff60b2a63a49390ef11881b52632311a37f6f79cc");

    public final String title;
    public final String fileName;
    public final String url;
    public final int bytes;
    public final String sha256;

    ReleaseAsset(String title, String repository, String tag, String fileName, int bytes, String sha256) {
        this.title = title;
        this.fileName = fileName;
        this.url = "https://github.com/" + repository + "/releases/download/" + tag + "/" + fileName;
        this.bytes = bytes;
        this.sha256 = sha256;
    }
}
