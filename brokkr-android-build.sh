#!/usr/bin/env bash
set -euxo pipefail
unzip -q brokkr-flash-2.4.8.zip -d work
git clone --depth 1 --branch v1.0.27 https://github.com/libusb/libusb.git work/libusb
NDK=/usr/local/lib/android/sdk/ndk/27.2.12479018
TOOLCHAIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
for spec in "arm64-v8a:aarch64-linux-android" "armeabi-v7a:armv7a-linux-androideabi"; do
  ABI=${spec%%:*}
  HOST=${spec#*:}
  PREFIX=/tmp/libusb-${ABI}
  mkdir -p "$PREFIX"
  cd work/libusb
  autoreconf -fi
  make distclean >/dev/null 2>&1 || true
  export CC="$TOOLCHAIN/${HOST}26-clang"
  export AR="$TOOLCHAIN/llvm-ar"
  export RANLIB="$TOOLCHAIN/llvm-ranlib"
  echo "Cross-compiling libusb for $ABI using $CC"
  ./configure --build=x86_64-pc-linux-gnu --host="$HOST" --prefix="$PREFIX" --disable-shared --enable-static --disable-udev --disable-examples-build --disable-tests-build
  make -j2
  make install
  cd ../../
  mkdir -p "app/prebuilt/$ABI"
  cp -a "$PREFIX/include" "app/prebuilt/$ABI/"
  cp -a "$PREFIX/lib" "app/prebuilt/$ABI/"
done
python3 - <<'PY'
from pathlib import Path
root=Path("work/brokkr-flash-2.4.8/src")
p=root/"core/prefetcher.hpp"
s=p.read_text()
s=s.replace("#include <condition_variable>", "#include <atomic>\n#include <condition_variable>")
s=s.replace("template <class Slot>\nclass TwoSlotPrefetcher", "struct PrefetchStopToken { const std::atomic<bool>* flag{}; bool stop_requested() const noexcept { return flag && flag->load(std::memory_order_acquire); } };\n\ntemplate <class Slot>\nclass TwoSlotPrefetcher")
s=s.replace("std::stop_token", "PrefetchStopToken")
s=s.replace("reader_ = std::jthread([this](PrefetchStopToken st) { reader_loop_(st); });", "reader_ = std::thread([this] { reader_loop_(PrefetchStopToken{&stop_requested_}); });")
s=s.replace("reader_.request_stop();", "stop_requested_.store(true, std::memory_order_release);")
s=s.replace("std::jthread reader_{};", "std::thread reader_{};\n  std::atomic<bool> stop_requested_{false};")
p.write_text(s)
p=root/"app/md5_verify.cpp"
p.write_text(p.read_text().replace("std::stop_token st", "brokkr::core::PrefetchStopToken st"))
p=root/"protocol/odin/group_flasher.cpp"
s=p.read_text()
s=s.replace("std::vector<std::jthread>", "std::vector<std::thread>")
s=s.replace("[&, d, i, orig](std::stop_token stt) {", "[&, d, i, orig] {")
s=s.replace("(s.op == Step::Op::Quit) || stt.stop_requested()", "(s.op == Step::Op::Quit)")
s=s.replace("std::stop_token stt", "brokkr::core::PrefetchStopToken stt")
s=s.replace("stt.stop_requested() || sent >= total_decomp", "sent >= total_decomp")
s=s.replace("stt.stop_requested() || sent >= file_sz", "sent >= file_sz")
p.write_text(s)
PY
mkdir -p app/src/main/java/com/oops/eros app/src/main/res/values
cat > settings.gradle <<'EOF'
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "BrokkrAndroid"
include(":app")
EOF
cat > build.gradle <<'EOF'
plugins { id 'com.android.application' version '8.7.3' apply false }
EOF
echo 'org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8' > gradle.properties
cat > app/build.gradle <<'EOF'
plugins { id 'com.android.application' }
android {
  namespace 'com.oops.eros'
  compileSdk 35
  ndkVersion '27.2.12479018'
  defaultConfig {
    applicationId 'com.jowi.brokkrflash'
    minSdk 26
    targetSdk 28
    versionCode 248
    versionName '2.4.8-android'
    ndk { abiFilters 'arm64-v8a', 'armeabi-v7a' }
    externalNativeBuild { cmake { cppFlags '-std=c++23'; arguments '-DANDROID_STL=c++_shared' } }
  }
  externalNativeBuild { cmake { path 'CMakeLists.txt'; version '3.22.1' } }
}
EOF
cat > app/CMakeLists.txt <<'EOF'
cmake_minimum_required(VERSION 3.22)
project(BrokkrAndroid LANGUAGES C CXX)
add_library(usb-1.0 STATIC IMPORTED)
set_target_properties(usb-1.0 PROPERTIES IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/lib/libusb-1.0.a")
target_include_directories(usb-1.0 INTERFACE "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/include/libusb-1.0")
set(BROKKR_ANDROID_LIBUSB_TARGET usb-1.0 CACHE STRING "" FORCE)
add_subdirectory(../work/brokkr-flash-2.4.8 brokkr-build)
EOF
cat > app/src/main/AndroidManifest.xml <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <uses-feature android:name="android.hardware.usb.host" android:required="false"/>
  <application android:theme="@style/AppTheme" android:label="Brokkr Flash" android:allowBackup="false">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
  </application>
</manifest>
EOF
cat > app/src/main/res/values/styles.xml <<'EOF'
<resources><style name="AppTheme" parent="android:style/Theme.Material.Light.NoActionBar"><item name="android:fontFamily">sans</item><item name="android:colorAccent">#1565C0</item></style></resources>
EOF
cat > app/src/main/java/com/oops/eros/MainActivity.java <<'EOF'
package com.oops.eros;
import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
public final class MainActivity extends Activity {
  static { System.loadLibrary("brokkr"); }
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setGravity(Gravity.CENTER);
    root.setPadding(28,28,28,28);
    TextView title = new TextView(this);
    title.setText("BROKKR FLASH");
    title.setTextSize(28);
    title.setGravity(Gravity.CENTER);
    TextView info = new TextView(this);
    info.setText("Brokkr 2.4.8 native Odin engine is bundled.\n\nThis is an engine-package test build. Device selection, USB permission handling and the flash-plan interface are not yet connected to the native JNI bridge. Do not flash with this build.");
    info.setTextSize(16);
    info.setGravity(Gravity.CENTER);
    root.addView(title);
    root.addView(info);
    setContentView(root);
  }
}
EOF
gradle --no-daemon assembleDebug
