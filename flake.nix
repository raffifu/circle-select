{
  description = "Circle Select: tools to build the Android app on NixOS";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs =
    { self, nixpkgs }:
    let
      # Google ships the Android build tools for x86_64 Linux and macOS only.
      systems = [
        "x86_64-linux"
        "x86_64-darwin"
        "aarch64-darwin"
      ];
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system);

      # Keep these in line with app/build.gradle.kts (compileSdk) and the Android
      # Gradle plugin's default build tools (AGP 8.13 uses 35.0.0).
      platformVersion = "36";
      buildToolsVersion = "35.0.0";

      pkgsFor =
        system:
        import nixpkgs {
          inherit system;
          config = {
            # The Android SDK is unfree. Building with this flake accepts the
            # Android SDK license, as Android Studio's setup would ask you to.
            allowUnfree = true;
            android_sdk.accept_license = true;
          };
        };

      toolsFor =
        system:
        let
          pkgs = pkgsFor system;
          android = pkgs.androidenv.composeAndroidPackages {
            platformVersions = [ platformVersion ];
            buildToolsVersions = [ buildToolsVersion ];
            includeEmulator = false;
            includeSystemImages = false;
            includeNDK = false;
            includeSources = false;
          };
          sdk = android.androidsdk;
          androidHome = "${sdk}/libexec/android-sdk";
          jdk = pkgs.jdk17;
          env = {
            ANDROID_HOME = androidHome;
            ANDROID_SDK_ROOT = androidHome;
            JAVA_HOME = jdk.home;
            # Gradle downloads its own aapt2, which can't run on NixOS. Use the
            # one from the Nix Android SDK instead.
            GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${androidHome}/build-tools/${buildToolsVersion}/aapt2";
          };
        in
        {
          inherit pkgs sdk jdk env;
        };
    in
    {
      devShells = forAllSystems (
        system:
        let
          t = toolsFor system;
        in
        {
          default = t.pkgs.mkShell (
            t.env
            // {
              packages = [
                t.sdk
                t.jdk
                t.pkgs.git
                t.pkgs.android-tools
              ];
              shellHook = ''
                echo "Android SDK ${platformVersion} and JDK 17 ready."
                echo "Build the APK with: ./gradlew :app:assembleRelease"
                echo "Or build and install it on a phone over adb with: nix run .#install"
              '';
            }
          );
        }
      );

      # nix run .#apk builds the APKs from the checkout you run it in. Extra
      # arguments go to Gradle, e.g. nix run .#apk -- --offline
      apps = forAllSystems (
        system:
        let
          t = toolsFor system;
          script = t.pkgs.writeShellApplication {
            name = "build-apk";
            runtimeInputs = [
              t.jdk
              t.pkgs.git
            ];
            text = ''
              export ANDROID_HOME=${t.env.ANDROID_HOME}
              export ANDROID_SDK_ROOT=${t.env.ANDROID_SDK_ROOT}
              export JAVA_HOME=${t.env.JAVA_HOME}
              export GRADLE_OPTS="${t.env.GRADLE_OPTS}"
              root="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
              if [ ! -x "$root/gradlew" ] || [ ! -d "$root/app" ]; then
                echo "Run this from inside the circle-select checkout." >&2
                exit 1
              fi
              cd "$root"
              ./gradlew :app:assembleDebug :app:assembleRelease "$@"
              echo
              echo "Release APK (signed with the debug key): $root/app/build/outputs/apk/release/app-release.apk"
              echo "Debug APK: $root/app/build/outputs/apk/debug/app-debug.apk"
            '';
          };
          app = {
            type = "app";
            program = "${script}/bin/build-apk";
            meta.description = "Build the APKs of the Circle Select app";
          };
          # nix run .#install builds the release APK and installs it on the phone
          # connected over adb (USB debugging on), as an update when it's there.
          installScript = t.pkgs.writeShellApplication {
            name = "install-apk";
            runtimeInputs = [
              script
              t.pkgs.android-tools
              t.pkgs.git
            ];
            text = ''
              root="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
              build-apk "$@"
              adb install -r "$root/app/build/outputs/apk/release/app-release.apk"
            '';
          };
        in
        {
          apk = app;
          default = app;
          install = {
            type = "app";
            program = "${installScript}/bin/install-apk";
            meta.description = "Build the release APK and install it over adb";
          };
        }
      );
    };
}
