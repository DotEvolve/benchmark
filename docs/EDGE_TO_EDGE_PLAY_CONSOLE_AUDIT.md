# Edge-to-Edge & Play Console Warnings Audit (#156, #157)

## Summary

Following the Jetpack Compose migration (v22–v28), two Google Play Console pre-launch / app content advisories reappeared for `targetSdk = 37` (`minSdk = 24`):

- **Issue #156**: *"Edge-to-edge may not display for all users"*
- **Issue #157**: *"Your app uses deprecated APIs or parameters for edge-to-edge"* (`android.view.Window.setStatusBarColor`, `android.view.Window.setNavigationBarColor`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` at `ni0.b`, `oi0.b`, `qi0.b`, `si0.b`, `s2.q`)

---

## 1. Deobfuscation Analysis of Issue #157

Inspecting the release R8 mapping (`app/release/mapping.txt`, versionCode 28) confirms that **100% of the flagged call sites originate inside Google's Jetpack `androidx.activity:activity:1.13.0` (`androidx/activity/EdgeToEdge.kt`)**, not in `net.dotevolve.benchmark.*` or third-party ad/Firebase SDKs:

| Obfuscated Symbol | Deobfuscated Class & Method | Source Location |
|---|---|---|
| `ni0.b` | `androidx.activity.EdgeToEdgeApi23.setUp` | `EdgeToEdge.kt:261-264` |
| `oi0.b` | `androidx.activity.EdgeToEdgeApi26.setUp` | `EdgeToEdge.kt:281-286` |
| `qi0.b` | `androidx.activity.EdgeToEdgeApi29.setUp` | `EdgeToEdge.kt:314-323` |
| `si0.b` | `androidx.activity.EdgeToEdgeApi35.setUp` | `EdgeToEdge.kt:351-402` |
| `s2.q` | `androidx.core.view.accessibility.AccessibilityNodeInfoCompat$$ExternalSyntheticApiModelOutline0.m(WindowManager.LayoutParams)` | R8 API-28 outline of `EdgeToEdgeApi28.adjustLayoutInDisplayCutoutMode` (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`) |

### Why this happens in `androidx.activity:activity:1.13.0`

- `EdgeToEdgeApi35.setUp` still sets `window.statusBarColor = Color.TRANSPARENT` and `window.navigationBarColor = Color.TRANSPARENT` alongside `WindowCompat.setDecorFitsSystemWindows(window, false)`.
- `EdgeToEdgeApi23`, `EdgeToEdgeApi26`, `EdgeToEdgeApi28`, and `EdgeToEdgeApi29` invoke `setStatusBarColor`, `setNavigationBarColor`, and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` at runtime only when `Build.VERSION.SDK_INT < 35` (for `minSdk = 24` backward compatibility).
- `WindowCompat.enableEdgeToEdge(Window)` in `androidx.core:core:1.19.1` also calls those exact same methods (`setStatusBarColor`, `setNavigationBarColor`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`).
- Play Console's static bytecode scanner flags any presence of these calls in the release DEX regardless of runtime `SDK_INT` guards. All legacy Material DatePicker / AppCompat / XML theme callers from earlier issue #52 are completely eliminated.

---

## 2. Analysis of Issue #156

All five app activities (`LauncherActivity`, `MainActivity`, `HistoryActivity`, `ResultDetailActivity`, `SettingsActivity`) already call `ComponentActivity.enableEdgeToEdge()` in `onCreate()`.

Play Console can still surface this non-blocking informational warning on `targetSdk >= 35` builds because:

1. **R8 minification (`isMinifyEnabled = true`)** renames/inlines `EdgeToEdge.enable$default` in release builds, which can prevent static bytecode heuristics from matching `enableEdgeToEdge()`.
2. **Third-party manifest activities** merged from dependencies (`com.google.android.gms.ads.AdActivity`, `com.appnext.ads.interstitial.InterstitialActivity`, `com.appnext.ads.fullscreen.FullscreenActivity`, `com.appnext.banners.BannerActivity`, `com.appnext.core.ResultActivity`, `com.appnext.core.result.ResultPageActivity`, `com.google.android.play.core.common.PlayCoreDialogWrapperActivity`, `com.google.android.gms.common.api.GoogleApiActivity`, etc.) do not call `enableEdgeToEdge()`.

---

## 3. UI & Inset Fixes Applied

Even though the Play Console static scanner flags Jetpack's own `EdgeToEdge` helper, a full Compose edge-to-edge audit identified real UI inset issues in app screens and dialogs that were fixed:

1. **System bar icon legibility with in-app theme override (`Theme.kt`, `LauncherActivity.kt`)**
   - `BenchmarkSettings` supports an in-app `Light` / `Dark` / `System` theme preference, whereas default `enableEdgeToEdge()` only inspects system `uiMode`.
   - Added `ComponentActivity.applyBenchmarkEdgeToEdge(isDarkTheme)` and a `LaunchedEffect(darkTheme)` inside `BenchmarkTheme` so status bar and navigation bar icon contrast stays accurate whenever the app theme differs from the OS theme.
   - Wrapped `LauncherScreen` in `BenchmarkTheme` + `Surface` with `safeDrawingPadding()` and applied system bar + display cutout insets to the in-app update `Snackbar` in `LauncherActivity`.

2. **Full-screen dialog edge-to-edge support (`MainActivity.kt` — `MetricsDialog`)**
   - Added `decorFitsSystemWindows = false` to `DialogProperties` (required for `usePlatformDefaultWidth = false` + `Modifier.fillMaxSize()` dialogs) and applied `Modifier.safeDrawingPadding()` before the `16.dp` margin so dialog actions (`View Results on Website`, `Export`, `Share`, `Close`) never overlap system bars or display cutouts.

3. **Removed double navigation bar padding (`MainActivity.kt` — `MainScreen`)**
   - `Scaffold` already includes navigation bar insets in its `PaddingValues`; removed the redundant `.navigationBarsPadding()` on the bottom Ad Banner container and added `.consumeWindowInsets(padding)`.

4. **Edge-to-edge scrolling without bottom clipping (`HistoryActivity.kt`, `SettingsActivity.kt`, `ResultDetailActivity.kt`)**
   - Moved `padding.calculateBottomPadding()` and horizontal cutout padding (`calculateStartPadding` / `calculateEndPadding`) inside the scrollable containers (`verticalScroll`) with `.consumeWindowInsets(padding)`, so content scrolls smoothly behind the navigation bar while remaining completely unobstructed at the bottom.
