# Forge OS — Phase 0: Project Scaffold

## What This Is

Phase 0 is the **buildable foundation** of Forge OS. It includes:

- Complete Android project structure with Gradle
- Chaquopy (Python 3.11) embedded in the app
- Hilt dependency injection wired up
- Jetpack Compose navigation scaffold
- Sandbox file system with security policies
- Shell and Python execution engines
- 4 screens: Chat, Workspace, Settings, Status

## Project Structure

```
forge-os-phase0/
├── build.gradle                          # Project-level Gradle
├── settings.gradle                       # Repositories & modules
├── gradle.properties                     # Build config
└── app/
    ├── build.gradle                      # App-level Gradle with all deps
    ├── proguard-rules.pro                # Obfuscation rules
    └── src/main/
        ├── AndroidManifest.xml           # App manifest with permissions
        ├── java/com/forge/os/
        │   ├── ForgeApplication.kt       # Hilt Application class
        │   ├── di/
        │   │   └── AppModule.kt          # DI bindings
        │   ├── data/sandbox/
        │   │   ├── SandboxManager.kt     # File system sandbox
        │   │   ├── SecurityPolicy.kt     # Command/import filtering
        │   │   ├── ShellExecutor.kt      # Shell execution
        │   │   └── PythonRunner.kt       # Chaquopy bridge
        │   ├── presentation/
        │   │   ├── MainActivity.kt       # Compose + Navigation
        │   │   ├── theme/
        │   │   │   ├── Theme.kt          # Dark/light themes
        │   │   │   ├── Color.kt          # Forge color palette
        │   │   │   └── Type.kt           # Typography
        │   │   └── screens/
        │   │       ├── ChatScreen.kt     # Main chat interface
        │   │       ├── ChatViewModel.kt  # Chat logic
        │   │       ├── WorkspaceScreen.kt
        │   │       ├── WorkspaceViewModel.kt
        │   │       ├── SettingsScreen.kt
        │   │       ├── SettingsViewModel.kt
        │   │       └── StatusScreen.kt
        │   └── domain/model/             # (empty, models inline for Phase 0)
        ├── python/forge_sandbox/
        │   ├── __init__.py
        │   ├── python_runner.py          # Restricted Python exec
        │   ├── file_ops.py               # File helpers
        │   ├── security.py               # AST import checker
        │   └── test.py                   # Chaquopy validation
        └── res/
            ├── values/
            │   ├── strings.xml
            │   ├── colors.xml
            │   └── themes.xml
            └── xml/
                ├── data_extraction_rules.xml
                └── backup_rules.xml
```

## How to Build

### Prerequisites
- Android Studio Hedgehog (2023.1.1) or newer
- JDK 17
- Android SDK 34
- NDK (for Chaquopy)

### Steps

1. **Open in Android Studio**
   ```bash
   # Extract forge-os-phase0.zip
   # Open the folder in Android Studio
   ```

2. **Sync Gradle**
   - Click "Sync Now" in the notification bar
   - This downloads all dependencies and sets up Chaquopy
   - **First sync takes 5-10 minutes** (downloads Python runtime)

3. **Build Debug APK**
   ```bash
   ./gradlew assembleDebug
   ```

4. **Install to Device**
   ```bash
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

   Or use the Run button in Android Studio.

### Expected Behavior (Phase 0)

When you launch the app:

1. **Chat Screen** opens with welcome message
2. Type anything → agent echoes back with workspace stats
3. Tap **Folder icon** → Workspace screen shows directory tree
4. Tap **Settings icon** → Settings screen for API keys (UI only, no storage yet)
5. Tap **Heart icon** → Status screen shows component health

### What Works
- ✅ App launches without crashes
- ✅ Chaquopy Python runtime loads
- ✅ Sandbox workspace created on first run
- ✅ File read/write/list/delete with path traversal protection
- ✅ Shell execution with command filtering
- ✅ Python execution with restricted builtins
- ✅ Navigation between 4 screens
- ✅ Dark/light theme support

### What Does NOT Work Yet
- ❌ No AI API integration (Phase 2)
- ❌ No actual chat agent loop (Phase 2)
- ❌ API keys not persisted (Phase 2)
- ❌ No memory system (Phase 4)
- ❌ No cron jobs (Phase 5)
- ❌ No plugins (Phase 7)
- ❌ No sub-agents (Phase 8)

## Next Phase

**Phase 1: Sandbox Hardening**
- Add comprehensive unit tests for path validation
- Add quota enforcement tests
- Add shell command fuzzing tests
- Improve error messages

**Phase 2: BYOK + Chat Agent**
- Add Retrofit API clients
- Implement SecureKeyStore with Android Keystore
- Build ReAct agent loop
- Connect chat UI to actual AI APIs

## Troubleshooting

### Chaquopy sync fails
Make sure you have NDK installed:
```
SDK Manager → SDK Tools → NDK (Side by side)
```

### Build fails with " Chaquopy not found"
Check that `settings.gradle` includes the Chaquopy Maven repository:
```gradle
maven { url "https://chaquo.com/maven" }
```

### App crashes on launch
Check logcat for Python initialization errors:
```bash
adb logcat -s "ForgeApplication"
```

## License

MIT — Forge OS is open source.
