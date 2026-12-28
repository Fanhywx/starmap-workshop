#!/usr/bin/env bash
# 无 Gradle 的 Android 构建脚本
# 依赖：aapt2、android.jar (API 34)、javac (JDK 8+)、d8 (r8.jar)、apksig.jar、keystore
set -e
cd "$(dirname "$0")"

: "${ANDROID_JAR:=/opt/android-sdk/platforms/android-34/android.jar}"
: "${JSON_JAR:=../desktop/lib/json.jar}"
: "${R8_JAR:=/opt/android-sdk/build-tools/r8.jar}"
: "${APKSIG_JAR:=/opt/android-sdk/build-tools/apksig.jar}"
: "${KEYSTORE:=build/key.p12}"
: "${KEYSTORE_PASS:=mapmaker123}"
: "${KEY_ALIAS:=mapmaker}"
OUT="${OUT:-../dist/星图地图工坊.apk}"

rm -rf build && mkdir -p build/classes build/gen build/res build/dex
aapt2 compile --dir res -o build/res.zip
aapt2 link -o build/unsigned.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml \
    --java build/gen build/res.zip --auto-add-overlay
javac -source 8 -target 8 -encoding UTF-8 -cp "$ANDROID_JAR:$JSON_JAR" \
    -d build/classes $(find src -name '*.java')
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 26 \
    --lib "$ANDROID_JAR" --classpath "$JSON_JAR" --output build/dex \
    $(find build/classes -name '*.class')

# 打包 classes.dex 进 APK
python3 - <<'PY'
import zipfile, shutil
shutil.copy('build/unsigned.apk', 'build/unaligned.apk')
with zipfile.ZipFile('build/unaligned.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
PY

# 用 apksig 签名（v2/v3）
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" \
        -dname "CN=MapMaker, OU=Dev, O=MapMaker, C=CN"
fi

cat > build/SignApk.java <<'JAVA'
import com.android.apksig.ApkSigner;
import java.io.File;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SignApk {
    public static void main(String[] args) throws Exception {
        String in = args[0], out = args[1], ksPath = args[2], ksPass = args[3], alias = args[4];
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (java.io.FileInputStream fis = new java.io.FileInputStream(ksPath)) {
            ks.load(fis, ksPass.toCharArray());
        }
        PrivateKey key = (PrivateKey) ks.getKey(alias, ksPass.toCharArray());
        X509Certificate cert = (X509Certificate) ks.getCertificate(alias);
        List<X509Certificate> chain = new ArrayList<X509Certificate>(Arrays.asList(cert));
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder(alias, key, chain).build();
        List<ApkSigner.SignerConfig> cfgs = new ArrayList<ApkSigner.SignerConfig>();
        cfgs.add(cfg);
        new ApkSigner.Builder(cfgs)
                .setInputApk(new File(in))
                .setOutputApk(new File(out))
                .setMinSdkVersion(26)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()
                .sign();
        System.out.println("signed: " + out);
    }
}
JAVA
javac -cp "$APKSIG_JAR" -d build build/SignApk.java
mkdir -p "$(dirname "$OUT")"
java -cp "$APKSIG_JAR:build" SignApk build/unaligned.apk "$OUT" "$KEYSTORE" "$KEYSTORE_PASS" "$KEY_ALIAS"
echo "built: $OUT"
