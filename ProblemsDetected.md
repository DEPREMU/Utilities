# Technical Audit Report: `CustomKeyboard` & React Native Integration

This document reports verifiable defects, race conditions, UX/accessibility bugs, bridge/UI issues, build/test gaps, and documentation mismatches identified via direct source-code inspection of `CustomKeyboard` (`app/native/Keyboard/`), its React Native bridge (`KeyboardModule`), companion UI (`KeyboardSettings/`), clipboard synchronization (`app/src/utils/services/clipboard/`), build/prebuild scripts (`scripts/app/`), and test suites (`app/native/tests/`, `scripts/tests/`).

> Previous findings fixed prior to this audit (such as `NeuralLanguageModelEngine`'s `ReentrantReadWriteLock`, atomic `.tmp` + `FileDescriptor.sync()` learned-backup writes, excluding `autocomplete_{en,es}.txt` from APK assets via `app/native/modules.json`, `API 27–30` wallpaper palettes, `API < 30` expiring OTP chips, and Canvas `ExploreByTouchHelper`) are reflected as verified where complete, while partial/incomplete fixes or remaining regressions are documented below.

---

## 1. Executive Summary

| Severity | Count | Affected Subsystems |
|---|---:|---|
| **Critical** | 1 | Lifecycle & Command Bus, Learned Backup Persistence (`CustomKeyboard`, `KeyboardCommandRepository`, `KeyboardModule`, `KeyboardSuggestionCoordinator`, `KeyboardSettingsRepository`) |
| **High** | 7 | Neural Concurrency & Memory Trim, Floating Window & Insets, Key/Accent Popups, Stylus Tracking, Voice Dictation State, Binary Trie Validation & Main-Thread I/O, Multilingual NLP & Memory Bounds |
| **Medium** | 7 | Settings Bounds & `DisplayMetrics`, Language Pack Metadata, Companion UI Error Handling & Stale State, Accessibility Focus & Action Hints, Touch Accent/Glide Disambiguation, Clipboard Strip Refresh & Private Mode Layout Height, Automated Test Coverage Gaps |
| **Low** | 3 | RichMediaDrawer Density Scaling, Dead Autocorrect Config (`len <= 2`), Incremental Prebuild Idempotency |
| **Total** | **18** | |

---

## 2. Detailed Findings

### `[KB-001]` Dropped Bridge Commands While Keyboard Is Hidden Causes Desynced Settings/Packs and Permanent Learned-Backup Revision Deadlock

- **Severity**: `Critical`
- **Location**:
  - `app/native/Keyboard/contracts/KeyboardCommandRepository.kt:L25-33`
  - `app/native/Keyboard/CustomKeyboard.kt:L501-502`, `L600-611`, `L713-743`, `L855-875`, `L963-984`
  - `app/native/Keyboard/KeyboardModule.kt:L154-169`, `L172-181`, `L249-324`, `L353-427`
  - `app/native/Keyboard/engine/KeyboardSuggestionCoordinator.kt:L366`, `L379-402`, `L477-488`, `L500-532`
  - `app/native/Keyboard/state/KeyboardSettingsRepository.kt:L487-503`, `L580-645`
- **Root Cause**:
  1. `KeyboardCommandRepository._commands` is a `MutableSharedFlow<Command>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)` with default `replay = 0`.
  2. `CustomKeyboard.onWindowHidden()` calls `stopObservers()`, cancelling `commandObserveJob`.
  3. While the user interacts with the companion React Native screen (`KeyboardSettingsScreen`), the IME window is hidden (`commandObserveJob == null`). Every `KeyboardModule` mutation (`updateKeyboardSettings`, `resetKeyboardSettings`, `importDictionaryAndNgrams`, `installLanguagePack`, `removeLanguagePack`) emits `ReloadSettings`, `ReloadDictionaries`, and/or `ReloadLanguagePacks` to zero collectors, silently discarding the events.
  4. When the IME reopens (`onStartInputView()`), `startObservers()` creates a new collector without replay, and `refreshAppearanceFromPrefsIfNeeded()` only reloads `themeManager` palette and `refreshRuntimeSettings()` dimensions/timings — it never reloads `currentLayoutStyle`, `lettersLayoutBackup`, custom symbol/special layouts, `autocompleteMode`, `personalDictionaryStore`, learned n-grams, or language packs.
  5. Crucially, `KeyboardModule.importDictionaryAndNgrams()` calls `settingsRepo.mergeOrReplaceLearnedBackup()`, which increments `sharedLearnedBackupRevision` (`KeyboardSettingsRepository.kt:L642`). Because `Command.ReloadDictionaries` was dropped, `suggestionCoordinator.knownBackupRevision` remains at its stale value. Every subsequent flush in `writeSnapshotIfDirtyOrForced()` (`KeyboardSuggestionCoordinator.kt:L517-530`) calls `saveLearnedBackupChecked(snapshot, expectedRevision = knownBackupRevision)`, receives `SaveBackupResult.STALE_REVISION`, aborts `drainFlushQueue()`, leaves `learnedDirty = true`, and never updates `knownBackupRevision`.
- **Failure Scenario / Reproduction**:
  1. Open any text field so `CustomKeyboard` starts (`knownBackupRevision = 0`), then dismiss the keyboard (`onWindowHidden()` cancels `commandObserveJob`).
  2. Open Settings -> Keyboard Settings in the app and import a backup bundle via `BackupSyncSection` (or change `layoutStyle` / `activeLanguagePacks` / `autocompleteMode`).
  3. `KeyboardModule.importDictionaryAndNgrams` increments `sharedLearnedBackupRevision` to `1` and sends `ReloadDictionaries` (dropped).
  4. Reopen the keyboard (`onStartInputView()` -> `startObservers()`) and type >= 5 learnable words or pause 2 seconds.
  5. Both debounced and batched flushes fail with `STALE_REVISION`; new bigrams, trigrams, and emoji counts fail to persist for the rest of the service lifetime.
- **Impact**: Permanent silent loss of learned typing history (bigrams, trigrams, emoji frequencies) across the IME service lifetime after any companion backup import, plus stale layouts, dictionaries, and language packs whenever companion settings are changed while the keyboard is hidden.
- **Recommended Fix**: Maintain monotonic dirty/version counters (or pending command flags) per domain (`settingsRevision`, `dictionaryRevision`, `languagePackRevision`) outside the UI collector lifecycle, reconcile missed revisions on `onStartInputView()`, and recover cleanly from `SaveBackupResult.STALE_REVISION` inside `persistenceIoLock` (reload disk/revision or merge before retrying) rather than silently failing forever. Add a Robolectric lifecycle test exercising `onWindowHidden()` -> `KeyboardModule.importDictionaryAndNgrams()` -> `onStartInputView()` -> typing -> `flushLearnedBackupNow()`.

---

### `[KB-002]` Racing Uncoordinated Neural Model Loaders and Main-Thread `rwLock.write` Stall on `onTrimMemory()`

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/engine/KeyboardSuggestionCoordinator.kt:L620`, `L684-740`, `L1212`, `L1224`
  - `app/native/Keyboard/engine/NeuralLanguageModelEngine.kt:L111-202`, `L204-241`
- **Root Cause**:
  1. `loadLanguageModelsFromAssets()` launches `languageModelsLoadJob` on `ioDispatcher` (`L690-697`, invoking `loadNeuralModelForPack(activeLanguageId, ...)` at `L694`), while `applyLanguagePack()` launches a separate `activeLanguageNeuralJob` (`syncNeuralModelForLanguageAsync`, `L705-714`, invoking `loadNeuralModelForPack(packId, ...)` at `L711`). Neither job cancels or joins the other, and `loadNeuralModelForPack()` checks `activeLanguageId != packId` (`L722`, `L734`) *outside* `NeuralLanguageModelEngine`'s lock. An older coroutine can overwrite `neuralEngine` with the prior pack's `.tflite` model or call `neuralEngine.unload()` after the newer coroutine loaded the active pack.
  2. `KeyboardSuggestionCoordinator.onTrimMemory()` (`L1224`, invoked on the Main UI thread) synchronously calls `neuralEngine.unload()`, acquiring `rwLock.write` (`NeuralLanguageModelEngine.kt:L238`). Although `cancelDictionaryLoad()` marks coroutines cancelled, neither `LiteRtRuntimeAdapter(...)` constructor (`Interpreter` initialization under `loadFromDirectory`'s `rwLock.write`, `L158-176`) nor `interpreter.run(...)` (`L209-226` under `rwLock.read`) checks coroutine cancellation, blocking the Main thread until native model load/inference finishes.
- **Failure Scenario / Reproduction**:
  1. Trigger `loadLanguageModelsFromAssets()` (on startup or language pack reload) while immediately switching `activeLanguageId` (calling `applyLanguagePack()`). Both `languageModelsLoadJob` and `activeLanguageNeuralJob` run concurrently on `Dispatchers.IO`.
  2. Alternatively, trigger `CustomKeyboard.onTrimMemory(TRIM_MEMORY_MODERATE)` on the Main thread while `loadFromDirectory` or `scoreNextWords` holds `rwLock`.
- **Impact**: Wrong or unloaded LiteRT model after language switches, and Main-thread ANR/jank risk when memory trim coincides with model initialization or inference.
- **Recommended Fix**: Funnel all neural model loads and unloads through a single serialized loader job/actor that checks current `activeLanguageId` and `evictionGeneration` right before loading, and schedule `neuralEngine.unload()` onto `ioDispatcher` (after cancelling/joining the single neural job) rather than acquiring `rwLock.write` on the Main thread. Add a unit test simulating concurrent `loadLanguageModelsFromAssets` + `syncNeuralModelForLanguageAsync` + `onTrimMemory`.

---

### `[KB-003]` Floating Mode Uses Full Display Height With Hardcoded `safeTopPx = 0` and Omits Post-Drag Accessibility Invalidation

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/CustomKeyboard.kt:L404-424`
  - `app/native/Keyboard/ui/KeyboardLayout.kt:L410-431`, `L443-445`, `L495-528`, `L559-576`
  - `app/native/Keyboard/ui/KeyboardFloatingController.kt:L46-59`, `L109-118`
- **Root Cause**:
  1. While `onComputeInsets()` reads the actual IME host window height (`window?.window?.decorView?.height` or `floatingHostLayout?.height` at `CustomKeyboard.kt:L417-419`), both `CustomKeyboard.onConfigurationChanged()` (`L405-408`) and `KeyboardLayout.applyFloatingContainerLayout()` (`L444-445`, `L495-507`, `L521-527`) pass `resources.displayMetrics.heightPixels` and hardcoded `safeTopPx = 0` to `KeyboardFloatingController`. On Android devices with status bar, display cutout, or navigation/gesture bar insets, `floatingHostLayout.height` is smaller than `displayMetrics.heightPixels`. When `floatingY` approaches `1.0f`, `floatingController.recomputeRect()` computes `top = displayMetrics.heightPixels - cardHeight`, pushing the bottom row and spacebar below the bottom of `floatingHostLayout`, clipping keys and misaligning `touchableRegion`.
  2. `applyFloatingRectToRoot()` (`KeyboardLayout.kt:L559-576`) called from drag gestures (`L411`, `L421`, `L429`) mutates `rootLayout` margins (`leftMargin`, `topMargin`) without invalidating `keyboardSurfaceView`'s `ExploreByTouchHelper` or emitting an accessibility window-content change, leaving cached TalkBack bounds stale until a layout rebuild.
- **Failure Scenario / Reproduction**:
  1. Enable floating mode on a portrait device with system navigation and status bars (`hostHeight < displayMetrics.heightPixels`), set `floatingY = 1.0`, and observe the bottom row/spacebar clipped below `floatingHostLayout`.
  2. With TalkBack enabled, drag the floating handle across the screen (`ACTION_MOVE` / `ACTION_UP`) and inspect virtual node screen bounds before typing.
- **Impact**: Bottom keys rendered/clipped out of bounds in bottom-docked floating positions and stale TalkBack virtual touch targets after dragging the floating keyboard.
- **Recommended Fix**: Resolve viewport bounds in `KeyboardLayout.applyFloatingContainerLayout()` and `onConfigurationChanged()` from `floatingHostLayout` height/window insets (`ViewCompat.getRootWindowInsets`) with actual `safeTopPx`, and trigger `accessibilityHelper.invalidateRoot()` (plus `TYPE_WINDOW_CONTENT_CHANGED` if accessibility is active) when `onDragFinished` or `applyFloatingRectToRoot` repositions the card. Add Robolectric tests covering inset-reduced host heights and post-drag accessibility invalidation.

---

### `[KB-004]` `KeyboardPopupController` Retains Stale `PopupWindow` Bounds on `update(-1, -1)` and Abandons Card Clamping on Wide Accent Popups

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/ui/KeyboardPopupController.kt:L103-128`, `L375-389`
- **Root Cause**:
  1. In `showKeyPreviewAt()` (`L103-128`), `textView.measure(UNSPECIFIED, UNSPECIFIED)` calculates updated `popupWidth` and `popupHeight` for the current character and computes `finalX`/`finalY` from those values, but when `popup.isShowing == true` (`L124-125`), it calls `popup.update(finalX, finalY, -1, -1)`. Passing `-1, -1` instructs Android's `PopupWindow` to retain its prior width and height until dismissed, clipping wider characters (`"i"` -> `"W"`) or updated preview font sizes.
  2. In `resolveHorizontalBoundsInWindow()` (`L380-389`), card-relative clamping is gated by `if (cardView != null && cardWidth in 1 until screenWidth && desiredPopupWidth <= cardWidth)`. Whenever an accent popup in floating or narrow one-handed mode is wider than `cardWidth`, it bypasses card clamping and falls back to full screen bounds instead of constraining the `HorizontalScrollView` container inside `cardWidth`.
- **Failure Scenario / Reproduction**:
  1. Rapidly press `'i'` then `'w'` (or change `keyPreviewTextSizeSp` while reusing the cached `PopupWindow`), causing `popup.isShowing` reuse via `update(finalX, finalY, -1, -1)` with narrower previous bounds.
  2. Long-press `'a'` (8 accent options) inside a compact floating card (`cardWidth < desiredPopupWidth`); the popup overflows outside the floating card frame.
- **Impact**: Clipped key-preview glyphs during rollover and floating-card boundary overflow for wide accent popups.
- **Recommended Fix**: Pass explicit `popupWidth, popupHeight` to `popup.update(finalX, finalY, popupWidth, popupHeight)`, and clamp `accentPopup` horizontal width to `cardWidth - 2 * margin` so `HorizontalScrollView` scrolls inside floating card bounds. Add a unit test verifying `popup.width`/`height` update between `"i"` and `"W"` when already showing.

---

### `[KB-005]` `StylusHandwritingController` Accepts Finger `ACTION_UP` Into Active Stylus Stroke When Stylus Pointer Is Lost or Unbound

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/ui/StylusHandwritingController.kt:L53-59`, `L107-122`
- **Root Cause**:
  - During `ACTION_UP` (`L107-116`), when `activeStylusPointerId != MotionEvent.INVALID_POINTER_ID` and `event.findPointerIndex(activeStylusPointerId)` returns `-1` (e.g., palm/multi-pointer cancellation dropped the stylus pointer while a finger remains as pointer `0`), `L109` falls back to index `0`: `event.findPointerIndex(activeStylusPointerId).takeIf { it >= 0 } ?: 0`.
  - Line `L114` then checks `if (!isHandwritingSessionActive && !isStylusToolType(event.getToolType(idx))) return false`. Because `isHandwritingSessionActive` is already `true` (set on stylus `DOWN` or `onStylusHandwritingStarted()` at `L57`), `!isHandwritingSessionActive` evaluates to `false`, allowing a `TOOL_TYPE_FINGER` `ACTION_UP` event to append the finger's coordinates to `activeStroke` and trigger `processCompletedStroke()` (likewise if `onStylusHandwritingStarted()` set `isHandwritingSessionActive = true` with `activeStylusPointerId = INVALID_POINTER_ID` before a finger `ACTION_UP`).
- **Failure Scenario / Reproduction**:
  1. Start stylus handwriting (`onStylusHandwritingStarted()` or stylus `DOWN` sets `isHandwritingSessionActive = true`).
  2. A resting palm/finger touches as pointer `0`; OS drops the stylus pointer without delivering stylus `ACTION_POINTER_UP`, then the finger lifts (`ACTION_UP` at pointer `0`, `TOOL_TYPE_FINGER`).
  3. `findPointerIndex(activeStylusPointerId)` returns `-1`, `idx` falls back to `0`, `L114` passes, and the finger lift point corrupts `activeStroke` or triggers an unintended fallback key tap/glide.
- **Impact**: Corrupted stylus ink strokes or spurious key/glide commits caused by accidental finger touches during active stylus sessions.
- **Recommended Fix**: Strictly require `isStylusToolType(event.getToolType(idx))` (and `event.findPointerIndex(activeStylusPointerId) >= 0` whenever `activeStylusPointerId != INVALID_POINTER_ID`) on `ACTION_UP`; if the active stylus pointer disappeared, cancel via `finishHandwritingSession()` and return `false`. Add a unit test in `TouchAndGestureTest.kt` sending a finger `ACTION_UP` while `isHandwritingSessionActive == true`.

---

### `[KB-006]` `VoiceInputController.toggle()` Restarts Dictation During `Processing` State Instead of Stopping, Stranding Partial Composing Spans

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/ui/VoiceInputController.kt:L45-59`, `L115-145`, `L235-240`
  - `app/native/Keyboard/CustomKeyboard.kt:L487-490`, `L568-571`
- **Root Cause**:
  - `VoiceInputController.toggle()` (`L53-59`) checks `if (isVoiceListening || pendingStartRunnable != null) stop() else start()`, even though `isSessionActive()` (`L45-51`) explicitly tracks `lastPartialText.isNotEmpty()`, `VoiceSessionState.Listening`, and `VoiceSessionState.Processing`.
  - Once `RecognitionListener.onEndOfSpeech()` runs (`L235-240`), it sets `isVoiceListening = false` and emits `VoiceSessionState.Processing` while `lastPartialText` still holds an active `setComposingText` span in the editor. Calling `toggle()` (long-pressing `,`) during `Processing` falls into `else -> start()`, which increments `sessionToken` (`L74`), causing the in-flight `onResults`/`onError` from the first session (`L217`, `L253`) to be dropped while never invoking `onFinishComposing()` or `onCancelComposing()` for the active composing span.
- **Failure Scenario / Reproduction**:
  1. Long-press `,` to start voice dictation; recognizer streams partial text (`"draft message"`) via `setComposingText`.
  2. Recognizer detects end of speech (`onEndOfSpeech()` -> `VoiceSessionState.Processing`, `isVoiceListening = false`).
  3. User long-presses `,` (`toggle()`) to cancel/stop before final results arrive. `toggle()` invokes `start()`, incrementing `sessionToken`, dropping the pending `onResults` callback, and leaving `"draft message"` in an uncommitted composing span.
- **Impact**: Orphaned partial speech text stuck with composing underline or duplicated on subsequent recognizer sessions.
- **Recommended Fix**: Update `VoiceInputController.toggle()` to check `if (isSessionActive()) stop() else start()` so `Processing` and non-empty `lastPartialText` sessions cancel/stop cleanly before starting a new session. Add a unit test in `GlideAndVoiceTest.kt` covering `toggle()` while in `VoiceSessionState.Processing`.

---

### `[KB-007]` Full `O(V + E)` `BinaryTrieDictionary.validateHeader(file)` Structural DFS Runs Twice Per Installed Pack on Main Thread and Never Checks Edge Order

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/engine/BinaryTrieDictionary.kt:L87-108`, `L178-296`
  - `app/native/Keyboard/engine/LanguagePackManager.kt:L323-325`, `L537-542`
  - `app/native/Keyboard/engine/KeyboardSuggestionCoordinator.kt:L595`, `L631`, `L686`, `L743`
- **Root Cause**:
  1. `BinaryTrieDictionary.validateHeader(file)` (`L178-296`) does not merely check the 32-byte header — it invokes `validateStructure()`, performing a full `O(V + E)` scan of all nodes and edges plus an iterative DFS over the entire trie. `LanguagePackManager.resolveActivePacks()` calls `readInstalledPackMetadata()` (`L323`, which runs `validateHeader(dictFile)` at `L540`) and immediately calls `BinaryTrieDictionary.validateHeader(it)` a **second time** (`L324`) for every installed or override pack.
  2. `KeyboardSuggestionCoordinator` calls `resolveActivePacks()` synchronously on the **Main UI thread** in `applyLanguagePack()` (`L595`), `preloadRemainingActivePacks()` (`L631`), `loadLanguageModelsFromAssets()` (`L686`), and `resolveActiveInkModelFile()` (`L743` — on every completed stylus stroke).
  3. Additionally, `BinaryTrieDictionary.findChild()` (`L87-108`) uses binary search assuming each node's edges `[firstEdge, firstEdge + edgeCount)` are sorted strictly by ascending unsigned 16-bit code unit, yet `validateStructure()` (`L221-296`) never verifies monotonic edge order (`prevCodeUnit < curCodeUnit`).
- **Failure Scenario / Reproduction**:
  1. Install an external language pack (or override `"en"`/`"es"` with a 150K-word `dict.udict2`), then type or lift a stylus: `resolveActivePacks()` executes two full-trie DFS validations on the UI thread per call.
  2. Install a `dict.udict2` pack whose edges on a node are unsorted (`'z'` before `'a'`): `installPack()` accepts it, but `contains()` / `findNode()` binary search silently returns `-1` for valid words.
- **Impact**: Main-thread UI stalls / ANR risk whenever installed language packs are active, and silent dictionary lookup misses on malformed unsorted-edge `UDICT2` packs.
- **Recommended Fix**: Run full `validateStructure()` once during `installPack()` (and in `fromByteBuffer`), verify ascending edge code units inside `validateStructure()`, cache/verify pack integrity cleanly off the Main thread rather than running 2x full-trie DFS per `resolveActivePacks()` call, and move `resolveActiveInkModelFile()` off the synchronous touch/stylus path. Add a test in `LanguagePackManagerTest.kt` verifying unsorted-edge `UDICT2` rejection.

---

### `[KB-008]` Bilingual Auto-Switcher Executes Main-Thread Fuzzy Trie DFS on Short Typos, Falls Back to EN/ES-Only Detector, and Loads Static Pack N-Grams Unbounded

- **Severity**: `High`
- **Location**:
  - `app/native/Keyboard/engine/KeyboardSuggestionCoordinator.kt:L1139`, `L1468-1511`, `L1534-1621`
  - `app/native/Keyboard/engine/KeyboardSuggestions.kt:L195-201`, `L207-218`
  - `app/native/Keyboard/engine/LanguageDetector.kt:L7-17`, `L40-92`
  - `app/native/Keyboard/engine/BigramModel.kt:L23-34`
  - `app/native/Keyboard/engine/PhrasePredictionEngine.kt:L29-39`
- **Root Cause**:
  1. `updateSuggestions()` calls `maybeSwitchDynamicLanguage()` synchronously on the **Main UI thread** (`L1139`). In `AutocompleteMode.BOTH`, whenever a user types a `< 4`-char token (`L1479-1484`) that misses an exact prefix hit in the active language snapshot (`hasPrefixOrFuzzyHitInSnapshot()`), `KeyboardSuggestions.kt:L199-200` falls back synchronously to `bestFuzzyMatchInSnapshot()` — executing a Damerau-Levenshtein DFS over the 150K-word binary trie on the UI thread.
  2. When fewer than 2 snapshots are cached yet (e.g., during async preload after `onTrimMemory()` or startup) or token switching does not fire, `L1508` falls back to `languageDetector.detect(before)` (`LanguageDetector.kt:L40-92`), which is hardcoded exclusively to `LanguageCode.EN` and `LanguageCode.ES`, ignoring any installed third-party packs (`fr`, `de`, etc.). Furthermore, when `activeToken.length >= 4` (`L1492`) fails single-token switch hysteresis, `maybeSwitchDynamicLanguage()` returns early without evaluating sentence context via `detectAcrossSnapshots`.
  3. `loadBigramModelFromPacks()` (`L1567`) and `loadTrigramModelFromPacks()` (`L1612`) invoke `BigramModel.addStatic` and `TrigramModel.addStatic` with zero size caps (unlike learned tables bounded at 20,000 / 50,000 entries). A pack archive under the 64 MiB uncompressed limit (`MAX_UNCOMPRESSED_BYTES`) can fill millions of static map entries on heap.
- **Failure Scenario / Reproduction**:
  1. In `BOTH` mode, type short typo tokens (`"qz"`, `"zx"`) lacking exact trie prefixes in the active pack; each keystroke runs full-trie fuzzy DFS on the Main thread inside `updateSuggestions()`.
  2. Install `"fr"` as active with `"en"`, trigger `onTrimMemory()`, and immediately type French words while snapshots reload: `languageDetector.detect(before)` only returns `EN` or `ES`.
  3. Install a custom pack containing oversized `bigrams.txt` / `trigrams.txt` (`<= 64 MiB` total uncompressed); unbounded `staticData` / `staticByPrefix` allocations cause high heap pressure or `OutOfMemoryError`.
- **Impact**: UI frame drops during short typo entry, failure to switch to third-party packs during startup/recovery or ambiguous long tokens, and unbounded JVM heap growth from installed n-gram files.
- **Recommended Fix**: Restrict the synchronous short-prefix guard in `hasPrefixOrFuzzyHitInSnapshot` to exact prefix hits (or move `maybeSwitchDynamicLanguage` into `suggestionsJob` on `defaultDispatcher`), allow `detectAcrossSnapshots` fallback for ambiguous `>= 4`-char tokens when sentence context disagrees, and enforce static entry caps in `BigramModel.addStatic` / `TrigramModel.addStatic`.

---

### `[KB-009]` `KeyboardSettingsDialogs` Seekbars Bypass `KeyboardSettingsRepository` Bounds (Allowing `0 ms` Tight Loops) and `loadRuntimeSettings()` Lacks Upper Clamps & Uses System `DisplayMetrics`

- **Severity**: `Medium`
- **Location**:
  - `app/native/Keyboard/ui/KeyboardSettingsDialogs.kt:L445-454`, `L516-552`, `L565-583`
  - `app/native/Keyboard/state/KeyboardSettingsRepository.kt:L144-191`, `L785-828`, `L860-891`, `L942-970`, `L1025-1039`, `L1164-1170`
  - `app/native/Keyboard/ui/KeyboardTheme.kt:L170-171`, `L512-524`
- **Root Cause**:
  1. `KeyboardSettingsDialogs` uses `minValue = 0` (`L528`, `L573`) and narrower/inconsistent bounds compared to `KeyboardSettingsRepository.applySettingsPatch()` (`L942-970`): `backspaceInitialIntervalMs` (`0..1000` vs `50..1000`), `backspaceMinIntervalMs` (`0..200` vs `20..500`), `swipeThresholdDp` (`0..50` vs `2..80`), `touchSlopDp` (`0..50` vs `2..60`), `keyGap` (`0..6` vs `0..16`), and `edgeRepeatIntervalMs` (`50..500` vs `30..1000`). Writing directly to `SharedPreferences` lets users set `backspaceMinIntervalMs = 0` or `backspaceInitialIntervalMs = 0`, scheduling `uiHandler.postDelayed(backspaceRepeatRunnable, 0L)` tight-loop repeats on hold.
  2. `loadRuntimeSettings()` (`L144-191`) omits clamping for `keyboardHeightFactor`, `maxSuggestions` upper bound (`coerceAtLeast(1)` without the `..8` cap from `L970`), `soundVolume`, and `soundRate`, and calculates `cornerRadiusPx` (`L186-190`) via `Resources.getSystem().displayMetrics` instead of window/service `resources.displayMetrics`.
  3. `applySettingsPatch()` silently drops wrong-typed values (`as? Number ?: return`, `as? Boolean ?: return` at `L786-822` rather than throwing), silently truncates `languagePackManifestUrl` (`L1033` `take(512)` instead of throwing above `maxLength`), silently resets all-invalid `activeLanguagePacks` lists to `["en","es"]` (`L1169`), and leaves `PREF_KEY_THEME_PRESET` stale when `customThemeEnabled` is patched without `themePreset` (`L865`, `L890`, making `getKeyboardSettings()` return `customThemeEnabled = true` alongside `themePreset != "custom"`).
- **Failure Scenario / Reproduction**:
  1. Open in-IME Spacebar settings -> Behavior -> Typing Speed, drag Backspace Minimum Interval slider to `0`, then long-press Backspace: repeat runnable re-posts with `0 ms` delay continuously.
  2. Call `updateKeyboardSettings({ customThemeEnabled: true })` without `themePreset`, then call `getKeyboardSettings()`: `themePreset` still reports `"system_dynamic"`.
- **Impact**: CPU/UI saturation during held Backspace at `0 ms`, inconsistent settings UX between IME and app dialogs, and state mismatch in exported settings.
- **Recommended Fix**: Align `KeyboardSettingsDialogs` `minValue`/`maxValue` bounds with `KeyboardSettingsRepository` constants, clamp all numeric fields inside `loadRuntimeSettings()`, use service `resources.displayMetrics` (or update `cornerRadiusPx` solely in `loadDimensions`), synchronize `theme_preset = "custom"` when `customThemeEnabled = true`, and reject invalid types/lengths uniformly in `applySettingsPatch()`.

---

### `[KB-010]` `LanguagePackManager.installPack()` Returns `isActive = true` Even When `activateOnInstall = false`

- **Severity**: `Medium`
- **Location**:
  - `app/native/Keyboard/engine/LanguagePackManager.kt:L248-249`
  - `app/native/Keyboard/KeyboardModule.kt:L358-384`, `L394-398`
- **Root Cause**: `LanguagePackManager.installPack()` unconditionally computes `val activeSet = activeCodes.mapNotNull { normalizeCode(it) }.toMutableSet().apply { add(normalizedCode) }` (`L248`) and passes `activeSet.contains(normalizedCode)` (`true`) into `readInstalledPackMetadata()`. In `KeyboardModule.installLanguagePack()`, when `activateOnInstall == false`, prefs are not updated to include `result.code`, yet `finalPack` is returned untouched with `isActive = true`.
- **Failure Scenario / Reproduction**: Call `keyboardModule.installLanguagePack({ code: "fr", localArchivePath: "...", activateOnInstall: false })`. The resolved `result.pack.isActive` is `true`, contradicting `listInstalledLanguagePacks()` (`isActive == false`).
- **Impact**: Callers inspecting `installLanguagePack`'s return metadata receive inaccurate activation status whenever `activateOnInstall` is `false`.
- **Recommended Fix**: Add an `activateOnInstall: Boolean = true` parameter (or stop adding `normalizedCode` inside `installPack()` unless requested) so `result.pack.isActive` matches persisted `active_language_packs`. Add a test case to `LanguagePackManagerTest.kt` / `BridgeAndSettingsResilienceTest.kt` asserting `isActive == false` when `activateOnInstall = false`.

---

### `[KB-011]` Companion UI Overwrites Native Active Packs With Stale Props and Swallows Backup Errors Without User Feedback

- **Severity**: `Medium`
- **Location**:
  - `app/src/features/KeyboardSettings/components/LanguagePacksSection.tsx:L184-187`, `L255-258`
  - `app/src/features/KeyboardSettings/components/BackupSyncSection.tsx:L42-55`, `L100-131`
- **Root Cause**:
  1. In `LanguagePacksSection.tsx`, both download and local archive install call `keyboardModule.installLanguagePack({ ..., activateOnInstall: true })` (which persists the new active list natively), then immediately compute `nextActive = Array.from(new Set([...activeLanguagePacks, result.code]))` using the React closure prop and call `await onActivePacksChanged(nextActive)`. This issues a redundant `updateKeyboardSettings` write + second `ReloadLanguagePacks` command and can revert concurrent active-pack changes if `activeLanguagePacks` prop is stale.
  2. In `BackupSyncSection.tsx`, `handleSyncToLocalStorage` (`L119-125`) and `applyImportWithMode` (`L42-55`, invoked inside the `alerts.showAlert` callback at `L62-65`) have no `try/catch`, leaving native/storage rejections unhandled with zero UI feedback. Furthermore, `handleImportFile` (`L112`) and `handleRestoreFromLocalStorage` (`L129`) silently `return` when `!isValidBackupBundle(...)` without displaying any error feedback.
- **Failure Scenario / Reproduction**:
  1. Import a malformed JSON file (e.g., `{}` lacking `personalWords`) or have `exportDictionaryAndNgrams` / `importDictionaryAndNgrams` reject in `BackupSyncSection`: the UI fails silently with no message (`feedbackText` unchanged) or triggers an unhandled promise rejection.
  2. Install a pack in `LanguagePacksSection` shortly after another setting toggled active packs: stale `activeLanguagePacks` prop overwrites native prefs.
- **Impact**: Silent failures / unhandled rejections during dictionary backup/restore and redundant/racy active-pack writes after language pack installation.
- **Recommended Fix**: Refresh installed packs/settings directly after `installLanguagePack(..., activateOnInstall: true)` without calling `onActivePacksChanged([...activeLanguagePacks, result.code])`, wrap `handleSyncToLocalStorage` and `applyImportWithMode` in `try/catch`, and surface localized error feedback when `isValidBackupBundle` fails. Add React component tests covering `LanguagePacksSection` and `BackupSyncSection`.

---

### `[KB-012]` `KeyboardSurfaceView.isFocusable = false` Blocks Non-Touch Focus Navigation and `MODE_SWITCH` Keys Falsely Advertise Long-Click in TalkBack

- **Severity**: `Medium`
- **Location**:
  - `app/native/Keyboard/ui/KeyboardSurfaceView.kt:L104-109`
  - `app/native/Keyboard/ui/KeyboardAccessibilityHelper.kt:L122-133`, `L159-165`
  - `app/native/Keyboard/CustomKeyboard.kt:L289-296`, `L1485-1509`
- **Root Cause**:
  1. `KeyboardSurfaceView` sets `isFocusable = false` (`KeyboardSurfaceView.kt:L106`), excluding the unified keyboard `Canvas` surface from Android D-pad / Switch Access / hardware-key view focus traversal even though sibling suggestion/clipboard buttons are focusable.
  2. `KeyboardAccessibilityHelper.onPopulateNodeForVirtualView()` (`L122-133`) marks all keys with `key.role == KeyRole.MODE_SWITCH` (`"123"`, `"{&="`, `"abc"`) as `isLongClickable = true` with `ACTION_LONG_CLICK`. However, `CustomKeyboard.surfaceAccessibilityKeyLongPress` (`L289-296`) and `handleSurfaceKeyLongPress()` (`L1485-1509`) have no handler for mode-switch keys (`hints` is empty on mode switches) and always return `false`. Similarly, `","` exposes `ACTION_LONG_CLICK` even when `themeManager.isVoiceInputEnabled` is `false`.
- **Failure Scenario / Reproduction**:
  1. Focus `"123"` or `"abc"` via TalkBack / `onPopulateNodeForVirtualView` in `AccessibilitySurfaceTest`: TalkBack announces `"Double tap and hold to long press"`, and invoking `ACTION_LONG_CLICK` returns `false` with no action.
  2. Traverse focusable views with Switch Access / keyboard Tab navigation: `KeyboardSurfaceView` is skipped due to `isFocusable = false`.
- **Impact**: Confusing/broken TalkBack long-press announcements on mode-switch keys and degraded Switch Access / focus-navigation reachability.
- **Recommended Fix**: Remove `key.role == KeyRole.MODE_SWITCH` from `supportsLongClick` (and gate `","` long-press advertisement on active voice input availability), and enable focusability + keyboard focus delegation (`dispatchKeyEvent` / `onFocusChanged`) to `KeyboardAccessibilityHelper` when non-touch accessibility/focus navigation is used.

---

### `[KB-013]` Vertical Accent Swipe Hijacks Steep Upward Multi-Key Glides and Blocks Angled Secondary Hints

- **Severity**: `Medium`
- **Location**:
  - `app/native/Keyboard/ui/KeyboardTouchController.kt:L591-654`
- **Root Cause**: In `PointerSession.onMoveStandard()`, vertical accent swipe (`L595-620`) is evaluated before glide initiation (`L628-653`) and commits eagerly inside `ACTION_MOVE` the instant `totalDy < -dims.accentSwipeThresholdPx` (`20 dp`) and `abs(totalDy) >= abs(totalDx)`.
  1. A user starting a fast, steep upward glide across rows (e.g., `'b'` -> `'g'` -> `'t'` or `'m'` -> `'i'`) immediately crosses `-20 dp` before crossing `3` letter keys or `1.65 * keyWidth` (`minGlideDistance` at `L640`), causing `isSwipeTriggered = true` (`L612`) to commit `hints[0]` and permanently block glide typing (`L629`: `!isSwipeTriggered`) for that stroke.
  2. Angled secondary hint selection (`selectedIndex = 1` if `totalDx < -accentSwipeThresholdPx`, `2` if `totalDx > accentSwipeThresholdPx` at `L603-607`) conflicts with the immediate `ACTION_MOVE` trigger (`L595-597` requires `abs(totalDy) >= abs(totalDx)` and fires on the first move sample exceeding `20 dp` vertically, before `abs(totalDx)` exceeds `20 dp`), making angled hints (`hints[1]`, `hints[2]`) difficult or impossible to trigger reliably.
- **Failure Scenario / Reproduction**: Glide swiftly upward from a lower-row key (`'z'`/`'x'`/`'c'`/`'v'`/`'b'`/`'n'`/`'m'`) toward the top row (`abs(dy) >= 20 dp`, `abs(dx) < abs(dy)`). Instead of activating glide trail after visiting 3 letters / `1.65 * keyWidth`, `onMoveStandard` commits a number/accent from `hints[0]` on `ACTION_MOVE` and cancels glide.
- **Impact**: Frequent false number/accent commits interrupting steep upward glide words, and unreliable selection of left/right angled top-row hints.
- **Recommended Fix**: Track accent swipe intent during `ACTION_MOVE` (updating preview feedback) and commit the selected accent glyph on `ACTION_UP` once glide-typing criteria (`glideVisitedLetters.size >= 3` or `dist >= minGlideDistance`) are not met, allowing angled `totalDx`/`totalDy` vector comparison at lift-off.

---

### `[KB-014]` `CustomKeyboard.refreshClipboardSource()` Keeps Stale Clipboard Entries After Copying and Password/`NO_SUGGESTIONS` Mode Wastes `56 dp` Layout Height on `View.INVISIBLE`

- **Severity**: `Medium`
- **Location**:
  - `app/native/Keyboard/CustomKeyboard.kt:L527-529`, `L1009`, `L1200-1213`, `L1245-1251`, `L1269-1278`, `L1356-1360`, `L1604`
- **Root Cause**:
  1. `refreshClipboardSource()` (`L1200-1213`) checks `if (ClipboardRepository.clipboardItems.value.isNotEmpty()) { renderClipboardSuggestions(); return }`, skipping `ClipboardRepository.loadSystemClipboard()`. When any prior entry is cached in `ClipboardRepository` (or when `ForegroundService` is not running), calling `copySelection()` (`L1272`) or opening the keyboard after an external copy renders the old list without incorporating the newly copied `primaryClip`.
  2. When `!areSuggestionsEnabled` (password fields or `TYPE_TEXT_FLAG_NO_SUGGESTIONS`), `onStartInputView()` (`L527-529`) calls `clearAndRenderEmptySuggestions(hideContainer = true)` (`L1245-1251`). Although `L1248` sets `suggestionsContainer.visibility = View.GONE`, it immediately calls `renderSuggestions(emptyList(), ...)`, whose tail (`L1359`) sets `container.visibility = if (displaySuggestions.isEmpty()) View.INVISIBLE else View.VISIBLE` — overwriting `View.GONE` with `View.INVISIBLE` and reserving `56 dp` (`suggestionBarHeightDp`) of blank height above the keys. (`rebuildLayout()` at `L1009` and `updateInputModeOnly()` at `L1604` also call `updateSuggestions()` without checking `areSuggestionsEnabled`.)
- **Failure Scenario / Reproduction**:
  1. Pre-populate 1 item in `ClipboardRepository`, stop/omit `ForegroundService`, select text and tap `Copy` (`copySelection()`): `clipboard.setPrimaryClip(...)` updates the OS clipboard, `refreshClipboardSource()` sees `isNotEmpty() == true` and returns early, and the newly copied text never appears in the clipboard strip.
  2. Focus a `TYPE_TEXT_VARIATION_PASSWORD` field: `suggestionsContainer.visibility` ends up as `View.INVISIBLE` (`56 dp` blank strip) instead of `View.GONE`.
- **Impact**: Missing newly copied clipboard items in the quick bar and `56 dp` wasted vertical screen height in sensitive fields.
- **Recommended Fix**: Have `copySelection()` prepend directly to `ClipboardRepository.prependEntry(text)` (or refresh `loadSystemClipboard` when system clip differs), and keep `suggestionsContainer.visibility = View.GONE` when `!areSuggestionsEnabled || !themeManager.isSuggestionsEnabled`. Add Robolectric tests verifying `View.GONE` in password fields and clipboard update after `copySelection()`.

---

### `[KB-015]` Critical Edge-Case Gaps Across Native and Companion Test Suites

- **Severity**: `Medium`
- **Location**:
  - `app/native/tests/` (`18` suites, `100` `@Test`s)
  - `scripts/tests/app/keyboardSettings.test.ts:L1-190`
- **Root Cause**: Across `100` host JVM `@Test` cases in `18` suites plus `1` macrobenchmark stub, multiple critical runtime interactions verified as defective in this audit lack test coverage:
  - No test simulates `CustomKeyboard.onWindowHidden()` followed by `KeyboardModule.importDictionaryAndNgrams()` / `updateKeyboardSettings()` / `installLanguagePack()` and `onStartInputView()` (`[KB-001]`).
  - No test exercises simultaneous `loadLanguageModelsFromAssets()` + `syncNeuralModelForLanguageAsync()` + `onTrimMemory()` (`[KB-002]`) or verifies rejection of unsorted edges in `BinaryTrieDictionary` (`[KB-007]`).
  - No test covers floating mode under system-bar-inset host height (`hostHeight < displayMetrics.heightPixels`) + post-drag accessibility invalidation (`[KB-003]`), `KeyboardPopupController` resize on `"i"` -> `"W"` (`[KB-004]`), post-stylus-loss finger `ACTION_UP` (`[KB-005]`), `VoiceInputController.toggle()` during `Processing` (`[KB-006]`), `KeyboardSettingsDialogs` `0 ms` interval clamping (`[KB-009]`), or `installPack(..., activateOnInstall = false)` metadata (`[KB-010]`).
  - On the TypeScript side, `scripts/tests/app/keyboardSettings.test.ts` only tests `keyboardSettingsHelpers.ts` and `KeyboardModule.ts` import guards; zero Jest tests render or test `KeyboardSettingsScreen.tsx`, `LanguagePacksSection.tsx`, or `BackupSyncSection.tsx` (`[KB-011]`).
- **Failure Scenario / Reproduction**: Running the existing test suites (`app-check-android` / `scripts-test`) does not execute any of the uncovered scenarios listed above, allowing these defects to remain undetected.
- **Impact**: High-severity lifecycle, revision-deadlock, UI clipping, and component integration regressions slip past CI gates.
- **Recommended Fix**: Add targeted unit/integration tests alongside each bug fix above and introduce React Native Testing Library / Jest tests for `LanguagePacksSection.tsx` and `BackupSyncSection.tsx`.

---

### `[KB-016]` `RichMediaDrawerView` Hardcodes `220 px` Unscaled Content Scroll Height

- **Severity**: `Low`
- **Location**: `app/native/Keyboard/ui/RichMediaDrawerView.kt:L107-111`
- **Root Cause**: `contentScroll` configures `LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 220)` using literal `220` pixels without multiplying by `context.resources.displayMetrics.density`.
- **Failure Scenario / Reproduction**: Open Emoji drawer (`InputMode.MEDIA`) on a modern `xxhdpi` (`3.0x`) or `xxxhdpi` (`4.0x`) phone: `220 px` collapses to `55–73 dp` (~1 emoji row tall), making category browsing cramped.
- **Impact**: Severely reduced vertical scrolling viewport for the emoji picker on high-DPI devices.
- **Recommended Fix**: Scale height with display density (`(220 * context.resources.displayMetrics.density).roundToInt()`, or tie it to `dimensions` / keyboard surface height).

---

### `[KB-017]` `autoCorrectThresholdShort` (`len <= 2`) Triggers Main-Thread Fuzzy Search Unnecessarily Before `InputProcessor` Rejects `< 3`-Char Words

- **Severity**: `Low`
- **Location**:
  - `app/native/Keyboard/engine/KeyboardSuggestionCoordinator.kt:L783`, `L792-802`, `L1726-1732`
  - `app/native/Keyboard/engine/InputProcessor.kt:L644-651`, `L764`
- **Root Cause**: `tryAutoCorrectOnSpace()` (`L783`) permits fuzzy autocorrect lookup for `currentWord.length >= 2`, reading `autoCorrectThresholdShort` for `len <= 2` (`L1729`) and running synchronous `suggestionEngine.bestFuzzyMatch()` across the trie (`L793`). Immediately afterward (`L801`), `InputProcessor.shouldApplyAutoCorrection()` (`L645`) unconditionally returns `false` for all words with `original.length < MIN_AUTOCORRECT_LENGTH` (`3`).
- **Failure Scenario / Reproduction**: Type an unknown 2-letter sequence (e.g., `"xz"`) and tap Space; `tryAutoCorrectOnSpace` completes a synchronous fuzzy DFS lookup using `autoCorrectThresholdShort`, finds any candidate, and then `shouldApplyAutoCorrection()` discards it.
- **Impact**: Wasted Main-thread CPU work on every unknown 2-letter token and dead threshold configuration (`len <= 2` never autocorrects).
- **Recommended Fix**: Either change `tryAutoCorrectOnSpace` guard (`L783`) to `currentWord.length >= MIN_AUTOCORRECT_LENGTH` (aligning `getAutoCorrectThreshold` `<= 3` short bucket with 3-char words) or decide explicitly whether 2-letter typos (e.g., `"ot"` -> `"to"`) should pass `MIN_AUTOCORRECT_LENGTH = 2`.

---

### `[KB-018]` `app-prebuild.ts` Manifest/String Merging Steps Are Non-Idempotent If Run Without Cleaning `app/android/`

- **Severity**: `Low`
- **Location**: `scripts/app/app-prebuild.ts:L48-56`, `L260-267`, `L305-325`, `L637-645`
- **Root Cause**: `Add intents to AndroidManifest`, `Modify AndroidManifest`, and `add to xml` perform blind string insertions via `.replace("</activity>", ...)`, `.replace("</application>", ...)`, and `.replace(/<\/(resource|resources)>/g, ...)`, checking only `android:scheme="utilities"` on `MainActivity` and `"VIEW_DOWNLOADS"` on `<queries>`. Although the normal script starts by deleting `app/android/` (`L48-56`), running steps incrementally against an existing `app/android/` tree duplicates `<service>`, `<receiver>`, `<provider>`, PDF intent filters, and all 434 `<string>` entries.
- **Failure Scenario / Reproduction**: Run `Add intents to AndroidManifest`, `Modify AndroidManifest`, or `add to xml` twice against an existing `app/android/` directory (or without clearing `values/strings.xml`).
- **Impact**: Duplicate manifest components or duplicate Android resource string errors during non-clean builds.
- **Recommended Fix**: Guard `<service>`/`<receiver>`/`<provider>`, PDF `<intent-filter>`, and `<string name="...">` insertions by checking existing component/resource names before appending.

---

## 3. Documentation vs. Code Discrepancies

The following concrete mismatches exist between [implementation-md/native-keyboard-readme.md](file:///home/depremu/Utilities/implementation-md/native-keyboard-readme.md) and the current implementation:

1. **Non-Existent Touch Listener Class Names (`native-keyboard-readme.md:L379-388`)**: The README touch table documents `SpaceTouchListener`, `BackspaceTouchListener`, and `ShiftTouchListener`. None of those classes exist; all touch/pointer handling lives inside `KeyboardTouchController.PointerSession` (`app/native/Keyboard/ui/KeyboardTouchController.kt:L238-655`).
2. **`active_language_packs` Stored Preference Type (`native-keyboard-readme.md:L467`)**: The `SharedPreferences` table lists `PREF_KEY_ACTIVE_LANGUAGE_PACKS` (`active_language_packs`) as `Set<String>` (`{"en", "es"}`). `KeyboardSettingsRepository.kt` stores and reads it as a JSON-serialized **`String`** (`prefs.getString(PREF_KEY_ACTIVE_LANGUAGE_PACKS, null)` / `putString(..., JSONArray(...).toString())` at `L1029`).
3. **`onStartInputView()` Voice Finalization vs Cancellation (`native-keyboard-readme.md:L187`)**: The README claims `onStartInputView()` calls `voiceController.stop()` "so any in-progress dictation composes cleanly into the prior editor before focus changes". In reality, `VoiceInputController.stop()` triggers `onCancelComposing()`, calling `inputProcessor.finishOrCancelComposingSpeech(null)` (`CustomKeyboard.kt:L206-208`) and **erasing** partial dictated speech (`finalizeAndStop()` is never called in `onStartInputView` or `onFinishInputView`).
4. **Media Mode Surface Composition (`native-keyboard-readme.md:L185`)**: The README says `onCreateInputView()` hosts `KeyboardSurfaceView` + `RichMediaDrawerView`, whereas `createRootLayout()` initially attaches only `KeyboardSurfaceView`, and `InputMode.MEDIA` mounts `RichMediaDrawerView` stacked **above** the still-visible `KeyboardSurfaceView` (`KeyboardLayout.kt:L268-300`) so the user can type into `searchInput` on the visible keyboard surface.
5. **`sendEnter()` Behavior (`native-keyboard-readme.md:L246`)**: The Editing table lists `sendEnter()` simply as dispatching `ACTION_DOWN` + `ACTION_UP` `KEYCODE_ENTER`, omitting `CustomKeyboard.sendEnter()` (`CustomKeyboard.kt:L660-675`), which also calls `finalizeVoiceIfActive()` and triggers retroactive N-1 word correction (`prepareRetroactiveCorrectionOnBoundary` / `applyPendingRetroactiveCorrection`) before sending `KEYCODE_ENTER`.
6. **Command Bus Reliability Caveat (`native-keyboard-readme.md:L111`, `L206`)**: Section 2 documents `KeyboardCommandRepository` as decoupling RN bridge calls from `CustomKeyboard`, while Section 3 documents that `onWindowHidden()` cancels `stopObservers()`, without noting that companion-app settings/pack/backup commands emitted while the IME window is hidden are silently lost (`[KB-001]`).
7. **2-Letter Autocorrect Threshold (`native-keyboard-readme.md:L254`, `L315`)**: Section 5 states `bestFuzzyMatch` uses `autoCorrectThresholdShort` for `len <= 2` (`0.75`), while Section 4 notes `MIN_AUTOCORRECT_LENGTH = 3`; because `InputProcessor.shouldApplyAutoCorrection()` (`L645`) runs after `bestFuzzyMatch()`, 2-letter words are never actually autocorrected (`[KB-017]`).
8. **Missing Long-Press Entry in Touch Table (`native-keyboard-readme.md:L374-388`)**: The Touch & Gesture table documents `, -> voiceController.toggle()`, `space -> openKeyboardConfigDialog()`, and `caps -> LOCK`, but omits `enter` long-press -> `switchToMedia()` (`CustomKeyboard.kt:L1503-1506`).
9. **Voice & Emoji Privacy Guard Attribution (`native-keyboard-readme.md:L217`)**: Claims `VoiceInputController` and `RichMediaDrawerView` immediately return when `!isLearningAllowed()`. In code, `VoiceInputController` itself has no privacy check (it passes text to `CustomKeyboard`'s callback, where `KeyboardSuggestionCoordinator.learnFromCommittedText()` enforces `isLearningAllowed()`), and `CustomKeyboard` sets `recordUsageOnSelect = false` on `RichMediaDrawerView` so emoji recents flow through `commitText()` -> `learnFromCommittedText()`. (Privacy isolation still holds end-to-end.)

---

## 4. Audited Areas With No Findings

The following audited subsystems satisfy their correctness, security, concurrency, and resource-cleanup invariants based on direct code verification:

1. **Input Queue Serialization & Hostile `InputConnection` Handling (`InputProcessor.kt`)**: `InputLogicHandler` (`InputProcessor.kt:L784-905`) serializes main-thread and background-thread mutations cleanly through an `UNLIMITED` channel + `executionLock` + `pendingQueuedCount`, catches per-task `CancellationException` while `job.isActive`, guards null/truncated `getTextBeforeCursor` in autocorrect/retroactive paths, and balances `beginBatchEdit()`/`endBatchEdit()` strictly via `if (began) ic.safeEndBatch()` in `finally`.
2. **Retroactive Context Correction & Revert Boundaries (`RetroactiveContextCorrector.kt`, `InputProcessor.kt:L164-260`, `L678-732`)**: Protected-token guards (digits, digit-prefixed words, internal uppercase, mid-sentence capitalized proper nouns, reverted words, cursor jumps) prevent false mutations, and immediate Backspace within `2500 ms` restores the pre-correction token cleanly while keeping word `N` intact.
3. **Privacy Isolation & Legacy `< API 30` OTP Quick-Paste (`OtpQuickPasteDetector.kt`, `InlineAutofillController.kt`, `KeyboardTelemetryTracker.kt`, `CustomKeyboard.kt`)**:
   - Password profiles (text/visible/web/numeric passwords) and `TYPE_TEXT_FLAG_NO_SUGGESTIONS` gate all writes to `BigramModel`, `TrigramModel`, `EmojiPredictorEngine`, `GlideAdaptationStore`, `PersonalDictionaryStore`, `pendingWordCounts`, `KeyboardTelemetryTracker`, and `keyboard_learned_backup.json` (`isLearningAllowed() == false`).
   - `OtpQuickPasteDetector` conservatively extracts 4–8 digit / `123-456` / keyword-paired codes while rejecting URLs, emails, and multi-sentence prose; chips expire strictly at `120_000 ms`, cancel pending `otpExpireRunnable` callbacks on click/`clearOtpChip`/`onWindowHidden`/`onDestroy`, leave the system clipboard intact, never log OTP strings, and bypass learning and telemetry.
4. **ZIP Extraction & Path Traversal Guards (`LanguagePackManager.kt:L106-152`, `L408-487`)**: `installPack()` uses per-code locks, constant-time SHA-256 verification, `ZipInputStream` (no symlink extraction), `MAX_ZIP_ENTRIES = 256`, `MAX_UNCOMPRESSED_BYTES = 64 MiB`, `ALLOWED_ARCHIVE_FILES` filename allowlisting, `ZIP_SLIP_REJECTED` traversal + canonical prefix verification, `<= 5 MB` LiteRT cap, and non-empty `neural_vocab.txt` enforcement (`MISSING_NEURAL_VOCAB`).
5. **Listener Registration/Unregistration Lifecycle (`CustomKeyboard.kt:L600-640`, `L713-771`, `KeyboardTheme.kt`)**: Coroutine jobs (`clipboardObserveJob`, `commandObserveJob`), `API 27–30` `OnColorsChangedListener`, `API < 30` `OnPrimaryClipChangedListener`, `uiHandler` callbacks, `SoundPool`, `SpeechRecognizer`, `KeyboardDialogHost`, and `PopupWindow` are registered idempotently and cleaned up without leaks or double-unregistration crashes. (`cachedPackSnapshots` is backed by `ConcurrentHashMap` at `KeyboardSuggestionCoordinator.kt:L351`, avoiding `ConcurrentModificationException` on concurrent reads.)
6. **TypeScript / Web Safety & 109-Key Bridge Contract Parity (`KeyboardModule.ts`, `typesNativeModules.d.ts`, `Settings.tsx`)**: All 18 Kotlin `@ReactMethod`s and all 109 keys in `KeyboardSettingsRepository.exportSettingsSnapshot()` match `KeyboardModuleType` and `KeyboardSettingsPayload` in `types/typesNativeModules.d.ts`. On Web/Electron, `KeyboardModule.ts` exports `null as never` without invoking `TurboModuleRegistry.getEnforcing`, and companion routes are gated behind `REPLACERS.isNative`.
7. **Dead Asset Removal & Uncompressed Asset Rules (`app/native/modules.json`, `scripts/app/app-prebuild.ts`, `app/native/autocomplete/`, `app/native/strings.xml`)**: Large raw wordlists `autocomplete_en.txt` (`~1.95 MB`) and `autocomplete_es.txt` (`~650 KB`) are excluded from `app/android/app/src/main/assets/` via `app/native/modules.json` `"exceptions"`; `app-prebuild.ts` configures `noCompress += ["dict"]` / `noCompress += ["tflite"]`, preserves `values-es/strings.xml`, injects `utilities` deep-link scheme + `CustomKeyboard` manifest entries, and all 434 resource keys in `app/native/strings.xml` are referenced by native Kotlin code.
