# Software Architecture Document
**Project Name:** wait for Beep! (Beep)  
**Package:** `il.co.bensavit.beep`  
**Target Platform:** Android (minSdkVersion 26, targetSdkVersion 36)  

---

## 1. Executive Summary & Project Overview

**"wait for Beep!"** is a high-performance Android application designed for speech-to-text audio transcription, voice processing, text summarization, and image description. The project adopts a **Hybrid AI Architecture** combining **offline, zero-latency local speech recognition** via native C++ Whisper (GGML engine) with **cloud-based generative AI analysis** via the Google Gemini AI SDK.

### Key Value Propositions
* **Privacy & Offline First:** Local transcription powered by `whisper.cpp` native binaries runs completely on-device without internet access or data transmission.
* **Hybrid Processing:** Users can seamlessly toggle between lightweight/medium local models (GGML binaries) and Google Gemini AI cloud models depending on connectivity, file type, and accuracy requirements.
* **Multi-Modal One-Stop Shop:** Processes audio, video, still images, and text documents. Summarizes text files, describes still images, and transcribes/summarizes audio and video media.
* **Hardware Acceleration:** Native C++ JNI bridge dynamically selects CPU SIMD-optimized binaries (`ARM64 FP16`, `ARMv7 VFPv4/NEON`, `x86_64`) based on runtime CPU feature detection.
* **Seamless System Integration:** Supports intent filters (`android.intent.action.SEND` / `SEND_MULTIPLE`) for media, image, and text files shared from external apps (`audio/*`, `video/*`, `image/*`, `text/*`, and `application/octet-stream` MIME types), in-app audio recording from device microphone, background execution resilience via Android `WorkManager`, and in-app software updates via Google Play App Update API (`InAppUpdateManager`).

---

## 2. Logical Partitioning & Architectural Layers

The codebase follows a modular **Model-View-ViewModel (MVVM)** pattern combined with a **Service/Repository** architecture. The application is logically partitioned into four distinct layers:

```mermaid
graph TD
    subgraph Application Host Layer
        APP[App Application]
    end

    subgraph Layer 1: Presentation and UI Layer
        MA[MainActivity]
        MVM[MainViewModel]
        TTVM[TranscriptionTaskViewModel]
        UID[Dialogs & UI Components<br/>HistoryFilePicker, ModelPickerAndDownloader]
        UM[InAppUpdateManager]
    end

    subgraph Layer 2: Service & Execution Layer
        WS[WhisperService Singleton]
        LW[LocalWhisper Singleton]
        TW[TranscriptionWorker WorkManager]
        CW[CleanupWorker WorkManager]
    end

    subgraph Layer 3: Native C++ & JNI Bridge Layer
        WL[WhisperLib JNI Wrapper]
        WC[WhisperContext]
        JN[jni.c C Bridge]
        GGML[Whisper-Core C/C++ Engine<br/>GGML SIMD / NEON / FP16]
    end

    subgraph Layer 4: Data, Storage & Utility Layer
        TR[TaskRepository<br/>SSOT & Encrypted Task Storage]
        MR[ModelRepository]
        SM[SettingsManager & EncryptedPrefs]
        AC[AudioConverter / MediaCodec]
        WE[WaveEncoder]
        DMH[DownloadManagerHelper<br/>Direct URLs / Hugging Face]
        DU[DriveDownloadManagerHelper<br/>Google Drive Files]
        LOG[Logger & LogBuffer]
        MU[ModelUtils]
    end

    subgraph External Services
        GEM[Google Gemini AI SDK]
        PLAY[Google Play App Update API]
    end

    %% Flow interactions
    APP --> MA
    APP --> CW
    APP --> SM
    APP --> MR
    MA --> MVM
    MA --> TTVM
    MA --> UID
    MA --> UM
    UM --> PLAY
    MVM --> WS
    MVM --> MR
    MVM --> SM
    TTVM --> TW
    TW --> WS
    WS -->|Offline Mode| LW
    WS -->|Cloud Mode| GEM
    LW --> WC
    WC --> WL
    WL --> JN
    JN --> GGML
    WS --> AC
    AC --> WE
    MR --> DMH
    MR --> DU
    MR --> MU
```

---

### Layer 1: Presentation & UI Layer (`il.co.bensavit.beep.ui`, `MainActivity`)

Responsible for handling user interactions, rendering system state, managing theme animations, and binding data streams to UI elements.

* **[MainActivity](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/MainActivity.java)**:
  * Single Activity layout host utilizing `ActivityMainBinding` (ViewBinding).
  * Handles incoming share intents (`SEND`, `SEND_MULTIPLE` with `audio/*`, `video/*`, and `application/octet-stream` MIME types).
  * Integrates `InAppUpdateManager` to perform flexible in-app software updates via Google Play (silent check on startup/resume, and manual update trigger).
  * Hosts toolbar menu actions (Select Audio Language, Model Downloader, Log Window, Gemini Configuration, Check for Updates, About, Record Audio).
  * Orchestrates interactive user onboarding prompts via `MaterialTapTargetPrompt`.
* **[MainViewModel](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/MainViewModel.java)**:
  * Presentation state facade exposing reactive `LiveData` streams (`taskUiItems`, `newlyAddedTaskKey`, `isProgressVisible`, `isGeminiSelected`, `currentModelName`, `downloadProgress`, `userMessage`, `appExecutionState`).
  * Authoritative Single Source of Truth (SSOT) for global offline model change locking via `isOfflineTransactionOrShareEventActive()`, isolating model modification guards from general task execution busy locks (`isExecutionBusy()`) to ensure parked `MODEL_MISSING` tasks do not lock unrelated UI controls.
  * Manages audio/video file conversion and preparation pipelines (`prepareAudioFile`), standardizing incoming non-WAV media files to 16kHz mono WAV format via `AudioConverter` and starting transcription tasks directly via `TaskExecutionCoordinator`.
  * Combines `TaskRepository.getTasksLiveData()`, sort order, active model defaults, and transient in-memory `TaskProgress` via `MediatorLiveData<List<TaskCardUiState>>` and `TaskCardUiStateMapper`.
* **[TaskExecutionCoordinator](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/TaskExecutionCoordinator.java)**:
  * Single-responsibility task execution orchestrator owned by `MainViewModel`. Manages the per-task `ViewModelStore`, atomic `startTask` / `resendTask` / `removeTask` / `clearAllTasks` lifecycles, automatic process-death `workId` re-attachment, transient in-memory `LiveData<Map<String, TaskProgress>>`, and one-shot completion callbacks (auto-copy and `OUT_OF_MEMORY` fallback). When `removeTask` is invoked on an active task, it queries `TaskEntry` for its `workId` and issues an explicit `WorkManager.getInstance(appContext).cancelWorkById(uuid)` call before deleting the entry from `TaskRepository`, ensuring background native C++ or Gemini API inference is cleanly aborted and resources are released.
* **[TranscriptionTaskViewModel](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/TranscriptionTaskViewModel.java)**:
  * Internal per-task WorkManager execution and observation wrapper owned exclusively by `TaskExecutionCoordinator` (never observed directly by `RecyclerView` ViewHolders). Enqueues tasks into a centralized, process-resilient sequential WorkManager queue (`TRANSCRIPTION_QUEUE_NAME = "beep_transcription_queue"`) using `ExistingWorkPolicy.APPEND_OR_REPLACE`. This guarantees serial inference execution for both offline (native C++) and online (Gemini cloud) tasks, eliminating native JNI engine collisions and cloud API rate-limit contention across screen rotations and process death.
* **Stateless Task Card Presentation Components (`il.co.bensavit.beep.ui.adapter`)**:
  * **[TranscriptionTaskAdapter](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/adapter/TranscriptionTaskAdapter.java)** & **[TranscriptionTaskViewHolder](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/adapter/TranscriptionTaskViewHolder.java)**: Stateless `ListAdapter` + ViewHolder rendering immutable `TaskCardUiState` snapshots via granular payloads (`PAYLOAD_EXPANSION_CHANGED`, `PAYLOAD_PROGRESS_CHANGED`, `PAYLOAD_CONTENT_CHANGED`) and forwarding all gestures upward through `TaskActionListener`.
  * **Pure JVM-Testable Models & Helpers**: `TaskProgress`, `TaskProgressParser`, `TaskResultParser`, `TaskCardUiState`, and `TaskCardUiStateMapper`.
* **Modular UI Components & Dialogs**:
  * **[HistoryFilePicker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/HistoryFilePicker.java)**: Bottom sheet / dialog for managing and selecting previously processed audio files.
  * **[ModelPickerAndDownloader](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/ModelPickerAndDownloader.java)**: Custom Material dialog displaying available remote models alongside local status badges via `ModelDownloadListAdapter`. Includes a neutral action button for quick access to Gemini API configuration and language-model conflict checking (`ModelUtils.isLanguageConflicting`) to warn users when an English-only model (`.en`) is selected with a non-English target language.
  * **[ModelDownloadListAdapter](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/ModelDownloadListAdapter.java)**: Specialized list adapter rendering model state badges (`Ready` with formatted file size, `Download Required`, `Corrupted` error status, or `Coming Soon`) and inline delete buttons for locally cached model binaries.
  * **Dialog Fragments & Pickers**:
    * `Language Selection Dialog (showLanguagePickerDialog)`: Single-choice `MaterialAlertDialog` mapping human-readable languages from `@array/languages` to ISO language codes (`auto`, `en`, `he`, `es`, etc.) from `@array/language_codes`. Updates `SettingsManager.setLanguage(code)` and `MainViewModel.language`.
    * `AboutDialogFragment`: App version, JNI/GGML/Gemini architecture highlights, live CodeQL Security Badge (`https://github.com/cue12/Beep/actions/workflows/codeql.yml`), Google Play Store feedback / feature request link (`request_feature`), manual update check action button (`checkForUpdatesManually()`), and scrollable third-party `NOTICE.txt` license viewer.
    * `LogWindowDialogFragment`: Real-time system log viewer with clipboard copy and log clearing capabilities.
    * `AudioRecordDialogFragment`: Dual-mode linear audio modal operating either in **Player Mode** (`existingFile != null`, read-only preview playback and optional transcription of history/task files with Record/Reset hidden) or **Recorder Mode** (`existingFile == null`, direct 16kHz mono 16-bit PCM `.wav` capture via `PcmWavRecorder` with append-only Pause/Resume, preview playback, explicit Reset, and Transcribe). Enforces a deterministic state machine via `AudioRecordControlStateEvaluator` with visual alpha feedback (`0.4f`).
    * **[AudioRecordControlStateEvaluator](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/dialogs/AudioRecordControlStateEvaluator.java)**: Pure functional evaluator with zero Android dependencies, calculating control visibility and enablement states (`isRecordVisible`, `isResetVisible`, `isRecordEnabled`, `isResetEnabled`, `isPlayEnabled`, `isRewindBackEnabled`, `isRewindForwardEnabled`, `isPlayIconPause`, `isTranscribeEnabled`, `isTranscribingNoticeVisible`) for JVM unit testing.
    * `GeminiConfigDialogFragment`: Gemini API key entry and model configuration interface.
    * `DownloadProgressDialogFragment`: Progress modal observing `MainViewModel.downloadProgress` (0-100%) and rendering a `LinearProgressIndicator` with download cancellation controls.
    * `DriveWebDownloadDialogFragment`: Embedded JavaScript- and cookie-enabled `WebView` modal used for resolving Google Drive anti-virus warning pages. Captures HTTP session cookies (`CookieManager`) and dispatches direct download links to `MainViewModel.onDriveUrlResolved()`.
    * **[TaskOptionsBottomSheetDialogFragment](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/dialogs/TaskOptionsBottomSheetDialogFragment.java)**: Contextual bottom-sheet options dialog presented when long-pressing a task card. Uses XML layout `dialog_task_options_bottom_sheet.xml` with vector icons, destructive red action styling, and Fragment Result API event dispatching (`REQUEST_KEY = "request_key_task_options"`). Adheres to SSOT (stateless argument bundling), SRP (view-only presentation), and UDF (emits action results up to `MainActivity`). Offers:
      * **Copy all text to clipboard**: Copies all output text (Summary, Description, and Transcription) to the system clipboard.
      * **Play Audio**: Plays the task's source audio file.
      * **Translate / Share for Translation**: Shares transcription text with installed translation apps (Google Translate, DeepL, Microsoft Translator, etc.) or system share chooser.
      * **Resend / Recover Task**: Re-enqueues transcription for the audio file with option to switch models or retry execution.
      * **View Task Log**: Displays execution log entries for the specific task.
      * **Rename File**: Renames the task's source audio file.
      * **Remove Task**: Removes the task entry from memory and `TaskRepository`.
    * **[SetupSessionDialogFragment](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/dialogs/SetupSessionDialogFragment.java)**: Dedicated first-run onboarding setup dialog presented by `MainActivity` when the app is launched in a bare state (`SettingsViewModel.isBareState() == true`). Enforces Single Responsibility Principle (SRP) by isolating engine setup decisions (downloading recommended Large Whisper model, opening model picker/Gemini config, or skipping setup) from interactive UI feature tap-target prompts (`TutorialManager`). Adheres to Unidirectional Data Flow (UDF) by emitting Fragment Result API events (`REQUEST_KEY = "request_key_setup_session"`) upward to `MainActivity`.
  * **Visual Customizations**: Custom animated drawables (`ShimmerDrawable`, `BackdropDrawable`, `BackgroundAnimator`).

---

### Layer 2: Service & Execution Domain Layer (`il.co.bensavit.beep.services`, `workers`, `single`)

Acts as the operational core, routing requests between offline C++ inference and online Gemini cloud services, managing native model lifecycles, and scheduling background jobs.

* **[WhisperService](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/WhisperService.java)** (Singleton Facade & Task Routing SSOT):
  * Central engine router delegating offline native transcription and online Gemini cloud transcription to focused single-purpose components.
  * **[WavHeaderValidator](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/WavHeaderValidator.java)**: Pure functional component with zero side effects for binary WAV header inspection (validates 16kHz mono 16-bit PCM format).
  * **[TranscriptionResultFormatter](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionResultFormatter.java)**: Pure functional component with zero side effects for segment and token formatting (`List<WhisperSegment> -> String`, `List<WhisperToken> -> String`), supporting plain text (`formatSegments`) and confidence-colored HTML (`formatColoredTokens`, `formatColoredSegments` matching `whisper-cli -pc`).
  * **[AudioPreparer](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/AudioPreparer.java)**: Encapsulates audio inspection, format conversion via `AudioConverter`, and temporary WAV cache file lifecycle cleanup.
  * **[TranscriptionRequestTracker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionRequestTracker.java)**: Thread-safe manager for request ID sets, cancellation flags, active counters, and callback wrapping.
  * **[NativeWhisperExecutor](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/NativeWhisperExecutor.java)**: Encapsulates native JNI inference execution, thread priority configuration (`Process.setThreadPriority`), progress updates, and OOM exception handling.
* **[GeminiService](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/GeminiService.java)** (Singleton Facade):
  * Public entry-point facade for online Gemini features, delegating specific responsibilities to focused sub-components in `il.co.bensavit.beep.services.gemini`.
* **`il.co.bensavit.beep.services.gemini` Subpackage (Single Responsibility Architecture)**:
  * **[GeminiRequestManager](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/gemini/GeminiRequestManager.java)**: Single Source of Truth (SSOT) for lock-free request lifecycle management, cancellation tracking, and active `ListenableFuture` cancellation.
  * **[GeminiApiClient](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/gemini/GeminiApiClient.java)**: SSOT for REST API model fetching (`https://generativelanguage.googleapis.com/v1beta/models`), model caching (`AtomicReference`), API key testing, and `GenerativeModel` / `ChatFutures` creation.
  * **[GeminiPromptRepository](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/gemini/GeminiPromptRepository.java)**: SSOT for reading prompt template assets (`gemini_prompt.txt`, `gemini_summary_prompt.txt`).
  * **[GeminiModelFallbackPolicy](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/gemini/GeminiModelFallbackPolicy.java)**: SSOT for model priority ordering (`getPrioritizedModels`), quota/rate-limit error classification (`isQuotaOrRateLimitError`), and user-facing error message localization.
  * **[TranscribeWithGeminiUseCase](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/gemini/TranscribeWithGeminiUseCase.java)**: Stateless domain pipeline orchestrating 2-phase Gemini audio transcription + summary generation and priority model retries.
* **[LocalWhisper](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/single/LocalWhisper.java)** (Singleton):
  * Manages the lifecycle of the native Whisper context (`WhisperContext`). Enforces a 3-minute idle auto-unload timer (`DEFAULT_IDLE_TIMEOUT_MS = 180_000L`), active task lease counting (`notifyTaskStarted` / `notifyTaskFinished`), and auto-reinitialization safeguards prior to executing native transcriptions.
* **[TranscriptionWorker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionWorker.java)** (`WorkManager` Worker):
  * **Engine Branching Decision Point**: Reads `KEY_USE_GEMINI` from WorkManager input data:
    - If `true`: Invokes `WhisperService.transcribeWithGemini(...)` (`TranscribeWithGeminiUseCase`).
    - If `false`: Auto-initializes `LocalWhisper` (if uninitialized) and invokes `WhisperService.transcribeSample(...)`.
  * Executes transcription jobs in a persistent background worker thread with task timeout safeguards.
* **[CleanupWorker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/workers/CleanupWorker.java)** (`WorkManager` PeriodicWorker):
  * Scheduled daily via `WorkManager` to clean up temporary audio files and shared cache data in `shared_files/` older than 7 days (`MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L`).

---

### Layer 3: Native C++ & JNI Bridge Layer (`com.whispercpp.java.whisper`, JNI)

Provides low-level interaction with hardware-accelerated binary libraries and the native GGML Whisper C++ engine.

* **[WhisperLib](file:///D:/Android/Projects/Beep/app/src/main/java/com/whispercpp/java/whisper/WhisperLib.java)**:
  * Java JNI library loader and native interface. Exposes `getTextSegmentTokens(contextPtr, index)` returning structured `WhisperToken[]` arrays directly from C.
  * Executes dynamic ABI detection (`CpuInfo`, `WhisperUtils`) to load optimal prebuilt binaries:
    * `libwhisper_vfpv4.so` (ARMv7 with VFPv4 acceleration)
    * `libwhisper_v8fp16_va.so` (ARM64 with FP16 vector arithmetic)
    * `libwhisper.so` (Generic ARM64 / x86 / x86_64 fallback)
* **[WhisperContext](file:///D:/Android/Projects/Beep/app/src/main/java/com/whispercpp/java/whisper/WhisperContext.java)**:
  * Java wrapper holding a native C memory pointer (`long contextPtr`) to the C++ `whisper_context`.
* **JNI Bridge (`app/src/main/jni/whisper/jni.c`) & `whisper-core`**:
  * C JNI bridge handling native callbacks (`onNewSegment`, `onProgress`), raw audio buffer copies (`float[] audioData`), multi-threaded CPU matrix multiplication, structured `WhisperToken` instantiation, and GGML tensor evaluation.
  * **Stateful UTF-8 Token Decoding**: Preserves multi-byte UTF-8 character boundaries across BPE token splits in `getTextSegmentTokens` using a carry buffer to prevent replacement character (``) corruption.
  * **Exception-Safe Stream Reading**: `inputStreamRead` loops over a bounded reusable byte array (`INPUT_STREAM_CHUNK_SIZE`) until requested bytes are filled, clearing pending Java JNI exceptions (`ExceptionClear`) on failure.
  * **JNI Caching & Bounds Checking**: Validates segment index bounds (`0 <= index < whisper_full_n_segments`) and caches `WhisperToken` constructor `jmethodID` during `JNI_OnLoad`.

---

### Layer 4: Data, Storage & Utility Layer (`il.co.bensavit.beep.data`, `utils`)

Handles persistence, dual-source model binary downloads, SHA-1 checksum verification, audio decoding, and file system operations.

* **[App Application Class](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/app/App.java)**:
  * Application entry point applying Material You Dynamic Colors (`DynamicColors.applyToActivitiesIfAvailable`).
  * Creates global `ExecutorService` thread pool (`Executors.newFixedThreadPool(Math.max(2, availableProcessors))`).
  * Monitors `onTrimMemory` levels to release native C++ resources during memory pressure when idle.
  * Enqueues daily `CleanupWorker` periodic WorkManager tasks.
* **[ModelRepository](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/ModelRepository.java)**:
  * **Multi-Host Storage Support (`ModelInfo`)**: Abstracts model sources via `HostType.OCI` (Oracle Cloud Infrastructure Object Storage `OCI_BASE_URL`), `HostType.DIRECT_URL` (direct CDN hosting, e.g. Hugging Face `MODEL_HOST_BASE_URL`), and `HostType.GOOGLE_DRIVE` (Google Drive file IDs).
  * **GGML Model Catalog**: Manages metadata and checksums for active models: `ggml-tiny.bin`, `ggml-tiny.en.bin`, `ggml-base.bin`, and `ggml-small.bin` (hosted via Oracle Cloud Infrastructure OCI).
  * **Asynchronous Off-Main Pipeline**: `loadLocalModel()` runs on a dedicated background `ExecutorService` thread pool.
  * **Directory Creation Guarantee**: Calls `dstFile.getParentFile().mkdirs()` prior to stream copying to eliminate `FileNotFoundException`.
  * **Asynchronous Thread Synchronization (`CountDownLatch`)**: Pauses download execution thread via `pendingLatch.await()` when Google Drive requires HTML/anti-virus confirmation, resuming seamlessly when `onDriveUrlResolved()` is dispatched from the WebView dialog.
  * **Stream Copy & SHA-1 Verification**: Streams downloaded files from Android `DownloadManager` content URIs (`content://`) into internal private app storage (`files/models/`). Automatically performs full SHA-1 checksum verification (`performFullVerification`) against expected hashes.
  * **Corruption Flagging & Fallbacks**: If SHA-1 validation fails, renames the corrupted file with a `_CORRUPTED` suffix, removes the system download task, and returns an error state to the presentation layer.
  * **Cancellation & Storage Maintenance**: Supports thread-safe cancellation via `AtomicBoolean downloadCancelled` and `manager.remove(downloadId)`, as well as model file deletion (`deleteDownloadedModel`, `clearDownloadedModels`).
* **[ModelInitializer](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/ModelInitializer.java)**:
  * Single-responsibility manager for local speech recognition engine (`WhisperContext`) pre-initialization.
  * **Asynchronous Pre-Warming**: Validates SSOT pre-warm requirements (offline mode active, model verified on disk, model uninitialized in native memory) and executes native JNI initialization (`LocalWhisper.INSTANCE.init`) off the main UI thread via `App.getExecutorService()`.
  * **Idle Evacuation Scheduling**: Ensures `LocalWhisper.scheduleIdleUnload()` (180s timeout) is scheduled upon native initialization when zero tasks are active.
* **[SettingsManager](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/SettingsManager.java)**:
  * Manages user preferences (chosen engine, active model name, Gemini model name, Gemini API key, preferred language, tutorial state). Uses `EncryptedSharedPreferences` (`BeepSecurePrefs`) with AES256 encryption for the Gemini API key, including legacy unencrypted preference migration.
  * **SSOT for Global Bare State (`isBareState` / `isBareStateLiveData`)**: Authoritatively computes when the app lacks transcription capabilities (no Gemini key in online mode or no Whisper model loaded in offline mode). Exposes reactive `isBareStateLiveData` to keep UI components synchronized without duplicating evaluation logic.
* **Utility Classes**:
  * **[InAppUpdateManager](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/InAppUpdateManager.java)**: Integrates Google Play App Update API (`AppUpdateManager`) to support flexible in-app software updates, download state listeners, and restart prompts.
  * **[ModelUtils](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/ModelUtils.java)**: Formats model display names and subtitles, computes SHA-1 checksums (`getFileSha1`), detects English-only models, and verifies language-model conflicts (`isLanguageConflicting`).
  * **[Logger](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/Logger.java)**: Central thread-safe logging utility maintaining an in-memory `logBuffer` and observer pattern (`LogListener`) for real-time inspection in `LogWindowDialogFragment`.
  * **[AudioConverter](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/AudioConverter.java)**: Uses Android `MediaExtractor` and `MediaCodec` to decode compressed audio formats (`.mp3`, `.m4a`, `.aac`, `.flac`, `.ogg`, `.opus`, `.webm`) into uncompressed 16kHz mono PCM. Invoked by `MainViewModel.prepareAudioFile()` during audio preparation.
  * **[WaveEncoder](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/WaveEncoder.java)**: Encodes raw PCM float arrays into valid WAV audio containers.
  * **[DownloadManagerHelper](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/DownloadManagerHelper.java)**: Handles direct HTTP model downloads using system `DownloadManager` with browser `User-Agent` headers and network fallback configuration (Wi-Fi and Mobile networks).
  * **[DriveDownloadManagerHelper](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/DriveDownloadManagerHelper.java)**: Specialized Google Drive helper. Inspects URLs via `HttpURLConnection` to detect direct downloads vs. HTML anti-virus confirmation pages, capturing session cookies (`Set-Cookie` header) and configuring `DownloadManager.Request`.
  * **[StorageUtils](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/StorageUtils.java)** & **[FileUtils](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/FileUtils.java)**: Manage directory creation (`models/`, `shared/`), file naming, and URIs.

---

## 3. End-to-End UI Flow Scenarios & User Journeys

This section details the core end-to-end user interaction scenarios, state transitions, dialog flows, and error-handling paths across the presentation layer.

### Scenario 1: First-Launch Onboarding & Interactive Tutorial Flow
* **Precondition:** Application launched for the first time (`ACTION_MAIN`), or user triggers the onboarding guide via the overflow menu ("Start Tutorial") or by long-pressing the top toolbar.
* **Trigger:** `MainActivity.onCreate()` checks `SettingsManager.isTutorialShown()`, or manual invocation resets `isTutorialShown()` to `false` and calls `showTutorialPrompt()`.
* **Flow:**
  1. `MainActivity` initializes `MaterialTapTargetSequence` anchored to key UI components in sequence:
     * **Step 1 (Output Card):** Welcome message & core usage instructions (WhatsApp audio long-press -> Share -> Beep).
     * **Step 2 (Engine Mode Toggle):** Demonstrates switching between Offline (Whisper C++) and Online (Gemini Cloud) modes via toolbar swipe or menu.
     * **Step 3 (Model Selection):** Guides user on selecting/downloading offline models, emphasizing that the Tiny model is of the lowest quality and should not be used for real conversions, while higher quality models take much more time to transcribe audio.
     * **Step 4 (Audio Language Selection):** Guides user on configuring their preferred transcription language if auto-detection misidentifies the audio language.
     * **Step 5 (History Button):** Highlights audio history and file picker access.
     * **Step 6 (Transcription Card Container):** Explains long-press gestures on transcription cards to copy text (long-press on transcription text) and remove individual task cards (long-press on card background).
     * **Step 7 (Sort Tasks Button):** Demonstrates sorting task cards in the container (newest or oldest first).
     * **Step 8 (Toolbar Menu):** Guides user to menu options (Select Audio Language, Record Audio, Select / Download Model, Configure Gemini, View Logs, and About) and notes that selecting "Start Tutorial" or long-pressing the toolbar replays this tutorial.
     * **Step 9 (Clear Button):** Demonstrates wiping active task views.
  2. Upon sequence completion (or skip), `SettingsManager.setTutorialShown(true)` is persisted, and a confirmation Snackbar is displayed.

---

### Scenario 2: External Media, Image & Text Sharing & Processing Flow
* **Precondition:** User selects a media file, image, or text file in an external app (e.g., WhatsApp, Voice Notes, Gallery, File Manager) and taps **Share**.
* **Trigger:** Incoming `Intent.ACTION_SEND` or `Intent.ACTION_SEND_MULTIPLE` with MIME types `audio/*`, `video/*`, `image/*`, `text/*`, or `application/octet-stream`.
* **Flow:**
  1. **Intent Interception:** `MainActivity.onNewIntent()` receives shared URI(s).
  2. **Engine & Mode Validation:**
     * *If Offline Mode (Whisper):* Validates if `LocalWhisper` is initialized with a verified GGML model. If an Image or Text file is shared while in Offline Mode, prompts the user via a Snackbar with an action button to switch to Gemini Online Mode.
     * *If Online Mode (Gemini):* Validates if Gemini API key exists in `SettingsManager`. If missing, displays Snackbar with action button to launch `GeminiConfigDialogFragment`.
  3. **File Import & Format Ingestion:** `MainViewModel.handleSharedUri()` streams file data via `ContentResolver` into private app history directory (`shared_files/`). Non-WAV audio/video files are converted to 16kHz mono WAV format (`AudioConverter`). Image and Text files skip audio conversion and are preserved in their native format.
  4. **Multi-Modal Gemini Execution:**
     * **Audio / Video:** 2-Phase pipeline (Transcription + Summary).
     * **Still Image:** 1-Phase pipeline (Image Description).
     * **Text Document:** 1-Phase pipeline (Text Summarization).
  5. **Task Card Rendering & UI State:**
     * Displays progress bar and real-time status updates (`statusTv`).
     * Renders output parsed by `TaskResultParser` into collapsible **Summary**, **Description**, and **Transcription** sections with long-press copy and expansion toggles.

```mermaid
graph TD
    A[External App Share Audio] -->|ACTION_SEND / SEND_MULTIPLE| B[MainActivity handleIntent]
    B --> C{Engine Selected?}
    
    C -->|Offline Whisper| D{Model Loaded?}
    D -->|No| E[Prompt Model Picker Dialog]
    D -->|Yes| G[Import Audio & prepareAudioFile -> Convert non-WAV to 16kHz WAV]
    
    C -->|Online Gemini| F{API Key Valid?}
    F -->|No| H[Prompt Gemini Config Dialog]
    F -->|Yes| G
    
    G --> I[Inflate Dynamic Task View Card]
    I --> J[Instantiate TaskViewModel with TaskKey]
    J --> K[Enqueue TranscriptionWorker WorkManager]
    K --> L[Stream Progress Updates to UI]
    L --> M[Display Formatted Result Card & Elapsed Time]
```

---

### Scenario 3: In-App Live Audio Recording & Read-Only Audio Player Flow
* **Precondition:** Application is open in foreground. Recorder Mode requires `AppExecutionState == IDLE` (toolbar **Record Audio** is disabled and guarded while transcribing); read-only Player Mode may be opened while another unrelated transcription is `RUNNING`.
* **Trigger:** User taps **Record Audio** in the toolbar (`R.id.action_record_audio`) for Recorder Mode, or selects **Play Audio** / a history clip for read-only Player Mode.
* **Flow:**
  1. **Permission Check (Recorder Mode):** Validates `Manifest.permission.RECORD_AUDIO`. If ungranted, requests permission via `ActivityResultContracts.RequestPermission()`.
  2. **Dialog Display:** Launches `AudioRecordDialogFragment` in Recorder Mode (`existingFile == null`) or read-only Player Mode (`existingFile != null`, hiding Record and Reset controls).
  3. **Direct WAV Recording Lifecycle (Recorder Mode):**
     * Captures Whisper-ready 16kHz mono 16-bit PCM audio directly into `record_<timestamp>.wav` in `cacheDir` via `PcmWavRecorder` (`AudioRecord`), updating the 44-byte WAV header in place on pause/stop without `MediaCodec` encoding or background stitching.
     * Supports append-only Pause/Resume directly onto the end of the active `.wav` file and an explicit **Reset** button while paused to discard the take and start over from `00:00`.
  4. **Actions:**
     * **Transport Controls (Rewind / Play-Pause / Forward / Record / Reset):** Own all recording and playback state transitions. Seeking (`±5s`) adjusts preview playback position only and never truncates recorded audio. In read-only Player Mode, playback and `±5s` seeking remain enabled during `AppExecutionState.TRANSCRIBING` for any unrelated file (`!isFileBeingTranscribed(file)`), while actively transcribing files stay locked and auto-unlock once their task completes.
     * **Transcribe / Setup & Transcribe / Describe:** In Recorder Mode, enabled only when paused with a valid audio file while `AppExecutionState == IDLE`. In read-only Player Mode, enabled when paused with a valid file while `AppExecutionState` is `IDLE` or `TRANSCRIBING` as long as that exact file is not currently `RUNNING` (`!isFileBeingTranscribed(file)`). Closes the dialog and routes the `.wav` or history file URI to `MainViewModel.handleSharedUri()` to execute immediately or append to the serial WorkManager queue.
     * **Cancel:** Stops active recording or playback, deletes any temporary in-app recording file in Recorder Mode, and dismisses the dialog without enqueuing tasks.

---

### Scenario 4: Offline Model Local File Import via Storage Access Framework (SAF)
* **Precondition:** Application is open. User triggers model downloader dialog (`ModelPickerAndDownloader`) from the top toolbar or menu.
* **Trigger:** User taps **"Import Local File..."** button in `ModelPickerAndDownloader`.
* **Flow:**
  1. `ModelPickerAndDownloader` delegates positive action to `MainActivity.launchLocalModelPicker()`.
  2. `MainActivity` launches SAF `ActivityResultContracts.OpenDocument()` picker with `*/*` MIME filter (Scoped Storage compliant, zero runtime storage permissions).
  3. User selects a `.bin` Whisper model file from `Downloads/`, external storage, or SD card.
  4. `MainActivity` forwards SAF `Uri` to `MainViewModel.importLocalModel()`, delegating to `ModelDownloadManager.importLocalModelFromUri()`.
  5. `ModelDownloadManager` updates reactive `LiveData` (`loadingModelName`, `downloadProgress`) and calls `ModelRepository.importModelFromUri()` on background `ExecutorService` thread.
  6. `ModelRepository` resolves display filename via `ContentResolver`, sanitizes `.bin` extension, streams chunked file copy (64KB buffer) into private app storage (`StorageUtils.getModelsDir()`), and verifies SHA-1 checksum against standard catalog hashes if matching a catalog model.
  7. Upon successful import and verification, `LocalWhisper` initializes native C++ context with the imported model, updates `SettingsManager` if selected as global default, and notifies UI via LiveData.

---

### Scenario 5: Engine Mode Switching & Dynamic Theming Flow
* **Trigger:** User clicks the `MaterialButtonToggleGroup` on the top toolbar (`button_offline` vs `button_online`).
* **Flow:**
  1. **User Interaction:** Selects either **Offline** (C++ GGML Whisper) or **Online** (Google Gemini AI Cloud).
  2. **State Validation:**
     * Switching to **Online**: Verifies Gemini API Key. Displays quick-action configuration prompt if key is missing.
     * Switching to **Offline**: Verifies `LocalWhisper` context initialization. Prompts model downloader if uninitialized. Warns user if `ggml-tiny.bin` model is loaded (testing notice).
  3. **Dynamic UI Adaptation:**
     * `MainViewModel.isGeminiSelected` LiveData updates.
     * `BackgroundAnimator` smoothly transitions canvas color scheme (Offline palette vs. Cloud palette).
     * `cardShimmer` reflects the currently `RUNNING` task's `executionConfig.useGemini` (falling back to global `isGeminiSelected` when idle).
  4. **Mid-Run Safety & Card-Scoped Separation:** Because every queued/running task carries its own immutable `TaskExecutionConfig`, top-level mode toggles, model selection, Gemini API key, audio language, and transcription options remain **unlocked mid-run** and only update global defaults for *future* tasks. Card-level actions (**Resend → Choose Model & Resend**, **`MODEL_MISSING` card setup**, and single-file setup in `AudioRecordDialogFragment`) apply **exclusively** to that card's `TaskExecutionConfig` without mutating global `SettingsManager` defaults. Only live microphone recording, UI display language, Clear All, and tutorial reset remain guarded while busy.

---

### Scenario 5: Model Management, Verification & Download Flow
* **Trigger:** User selects "Download / Switch Model" from menu, clicks the model status subtitle, or picks a model from a card-level action.
* **Flow:**
  1. **Deferred Native Loading & Targeted Deletion Guard:**
     * Changing or switching global offline models is strictly prohibited while an offline transaction is active (an offline transcription task is running in `TaskRepository` or native `WhisperService` is busy) or a share event is active in offline mode (`AppExecutionState` in shared URI preparation or a pending shared model task event is active in offline mode). `ModelPickerAndDownloader` and `ModelDownloadManager` block global model switching and notify the user via a Toast (`R.string.cannot_change_offline_model_while_active`).
     * `ModelDownloadManager.loadLocalModel(modelName, persistAsGlobalDefault, onComplete)` supports downloading and verifying `.bin` files when no active offline transaction or share event is in progress.
     * Deleting a downloaded model via `ModelDownloadManager.deleteDownloadedModel(modelName)` is blocked **only** when `isOfflineModelInUse(modelName)` reports that an active/queued offline task or busy `LocalWhisper` instance is using that exact file; unused models can be deleted mid-run.
  2. **Dialog Display & Model List Adapter:**
     * `ModelPickerAndDownloader.show(..., applyToGlobalSettings, listener)` displays available models via `ModelDownloadListAdapter`.
     * Shows file size for valid local binaries (`Model status: Ready (XX MB)`), error indicator for corrupted models (`Model status: Corrupted`), and inline delete buttons guarded per-model by `isOfflineModelInUse()`.
     * When `applyToGlobalSettings == false` (card-scoped Resend or pending card setup), global `isGeminiSelected` and `modelName` are never modified.
  3. **Selection & SHA-1 Integrity Verification:**
     * User selects a model. `ModelRepository.verifyModel()` checks file existence, non-zero file size, and absence of the `_CORRUPTED` file suffix.
     * If existing file passes verification, execution jumps directly to native context initialization (Step 7).
     * If file is missing or corrupted, invalid files are purged, and the download pipeline is initialized.
  4. **Host Determination & Download Pipeline Execution:**
     * **OCI Storage Host Pipeline (Oracle Cloud Infrastructure):**
       * `ModelRepository` identifies `HostType.OCI` and constructs the full URL using `OCI_BASE_URL` (`https://axkx8ogwzsi4.objectstorage.il-jerusalem-1.oci.customer-oci.com/n/axkx8ogwzsi4/b/beep-app-storage/o/`).
       * Enqueues task using `DownloadManagerHelper.enqueueDownload()`. `MainActivity` displays `DownloadProgressDialogFragment` modal.
     * **Direct URL Host Pipeline (e.g. Hugging Face CDN):**
       * `ModelRepository` identifies `HostType.DIRECT_URL` and retrieves full download URL via `ModelInfo.getFullDownloadUrl()`.
       * Enqueues task using `DownloadManagerHelper.enqueueDownload()`. `MainActivity` displays `DownloadProgressDialogFragment` modal.
     * **Google Drive Host Pipeline:**
       * `ModelRepository` identifies `HostType.GOOGLE_DRIVE` and calls `DriveDownloadManagerHelper.resolveDirectUrl(fileId)`.
       * *Clean Direct Link:* If resolved URL is direct, enqueues immediately via `DriveDownloadManagerHelper.enqueueDirectDownload()` with captured headers and browser `User-Agent`.
       * *HTML Warning Fallback:* If Google Drive returns an HTML anti-virus / size warning page, `ModelRepository` emits `onHtmlConfirmationRequired()`, pauses its execution thread using a `CountDownLatch`, and posts `driveConfirmationRequest`.
       * `MainActivity` dismisses the progress dialog and opens `DriveWebDownloadDialogFragment`. The embedded `WebView` loads the warning page. Once the user clicks confirm or the redirect URL (`confirm=`) is intercepted, `CookieManager` captures session cookies and calls `MainViewModel.onDriveUrlResolved()`.
       * `ModelRepository` receives the resolved URL/cookies, unblocks its thread latch, and enqueues the download via `DriveDownloadManagerHelper.enqueueDirectDownload()`.
  5. **Background Progress Polling, Comprehensive Failure Logging & Directory Guarantee:**
     * `ModelRepository.waitForDownloadManager()` polls `DownloadManager` status every 500ms on a background `ExecutorService` thread, posting 0-100% progress updates to `downloadProgress` LiveData.
     * Guarantees parent directory creation (`dstFile.getParentFile().mkdirs()`) to prevent `FileNotFoundException`.
     * Logs explicit diagnostic error details on failure, including enqueue failures (`downloadId == -1`), `DownloadManager` failure reason codes (`COLUMN_REASON`), missing content URIs, and stream copy IOExceptions.
  6. **Stream Copy, SHA-1 Checksum Validation & Valid File Preservation:**
     * Upon `STATUS_SUCCESSFUL`, streams content from system `DownloadManager` content URI (`content://`) into `files/models/{modelName}`.
     * Runs full SHA-1 hash calculation (`performFullVerification()`). If SHA-1 fails, logs expected vs. actual computed hashes, renames destination file to `{modelName}_CORRUPTED`, removes the system download entry, and alerts the UI.
  7. **Native Context Initialization & UDF Failure Handling:**
     * On successful download and SHA-1 verification, `LocalWhisper.INSTANCE` sets the new model path and calls `init(application)`.
     * Frees previous C++ native heap memory, allocates new model memory, and updates the toolbar subtitle (e.g., `Model: Whisper Base`).
     * If native initialization throws an exception (e.g., low memory/OOM), `ModelRepository` logs the exception while **preserving intact, SHA-1 verified model files on disk** (preventing deletion of valid 500MB downloads).
     * UDF typed completion callbacks (`onComplete(boolean success)` / `Consumer<Boolean>`) notify `ModelDownloadManager` and `ModelPickerAndDownloader`. `onModelReady` is triggered **only** on explicit success; errors properly trigger `onError` and dismiss loading states.

```mermaid
graph TD
    A[User Selects Model] --> B{Transcription Active?}
    B -->|Yes| C[Block Selection & Show Toast Warning]
    B -->|No| D{File Exists Locally & Valid?}
    
    D -->|Yes & Valid| E[Load Model via LocalWhisper JNI]
    D -->|Corrupted / Invalid| F[Delete Bad File & Start Download]
    D -->|No| G[Start Download Pipeline]
    
    F --> G
    G --> H{Host Type?}
    
    H -->|OCI / DIRECT_URL / HuggingFace| I[DownloadManagerHelper Enqueue]
    H -->|GOOGLE_DRIVE| J[DriveDownloadManagerHelper resolveDirectUrl]
    
    I --> K[Show DownloadProgressDialogFragment]
    J --> L{HTML Virus Scan Warning?}
    
    L -->|No| I
    L -->|Yes| M[Emit onHtmlConfirmationRequired & Pause Thread via Latch]
    M --> N[Show DriveWebDownloadDialogFragment WebView]
    N --> O[User Confirms & WebView Intercepts Redirect + Cookies]
    O --> P[onDriveUrlResolved & CountDownLatch Unblocks Thread]
    P --> I
    
    K --> Q[waitForDownloadManager Background Loop]
    Q --> R[Ensure models/ Dir & Stream Copy Content URI to File]
    R --> S{SHA-1 Checksum Valid?}
    
    S -->|Valid| E
    S -->|Invalid| T[Rename file to _CORRUPTED & Report Error]
    
    E --> U[Update Toolbar Subtitle & Enable Offline Engine]
```

---

### Scenario 6: Audio History Browsing & Reprocessing Flow
* **Trigger:** User taps the **History** bottom bar button (`R.id.button_history`).
* **Flow:**
  1. **Bottom Sheet Dialog:** Opens `HistoryFilePicker` bottom sheet.
  2. **Asynchronous Scanning:** `ExecutorService` scans `shared_files/` directory in background thread.
  3. **Metadata Extraction:** Utilizes `MediaMetadataRetriever` to extract audio duration, file size, and creation timestamps without blocking UI thread.
  4. **Sorting & Empty Controls:** User can toggle sorting between File Date (descending) and File Name via the top sort button, or tap the top **Empty** trash icon button (`R.id.button_empty_history`) to confirm and delete all writable media files from the `shared/` directory while preserving read-only files (such as `jfk.wav` and non-writable files) and active transcription inputs via `SharedHistoryStorage.emptyWritableMediaFiles`.
  5. **Item Actions:**
     * **Click:** Selects media file, closes history picker, and opens the audio player/recorder dialog (for audio/video) or immediately creates a transcription/description task (for images/text).
     * **Long-Click:** Displays confirmation dialog allowing permanent deletion of non-read-only files from device storage.

---

### Scenario 7: Configuration, Logs & System Diagnostics Flow
* **Audio Language Selection (`showLanguagePickerDialog`):** Single-choice dialog mapping human-readable audio languages to ISO codes (`auto`, `en`, `he`, `es`, etc.). Updates `SettingsManager.setLanguage(code)` and `MainViewModel.language`. The selected language code is passed into `taskViewModel.runTranscription()` and forwarded to `WhisperService` / C++ Whisper engine for explicit transcription language control.
* **Gemini Configuration (`GeminiConfigDialogFragment`):** Modal dialog to view, edit, or test stored Gemini API key. Features real-time "Test Key" validation (`testGeminiApiKey`), localized feedback messages (`error_key_empty`, `key_valid`, `key_invalid`), progress indicator (`progress_test_key`), and direct tutorial video link (`action_gemini_help`).
* **Log Diagnostics (`LogWindowDialogFragment`):** Real-time log inspection dialog displaying memory buffer logs collected by `Logger`. Provides "Copy Logs" clipboard action and "Clear Logs" button.
* **About Screen (`AboutDialogFragment`):** Displays application version details, architecture highlights (JNI/GGML/Gemini), live CodeQL Security badge link (`https://github.com/cue12/Beep/actions/workflows/codeql.yml`), Google Play Store feedback/feature request link (`request_feature`), manual update check action button (`checkForUpdatesManually()`), and scrollable third-party `NOTICE.txt` license viewer.
* **Task Workspace Management:**
  * **Clear Tasks (`buttonClear` Click):** Clears all active task cards from `transcriptionContainer` while keeping the native model loaded in memory for fast subsequent transcriptions.
  * **Clear & Release Resources (`buttonClear` Long-Press):** Clears all active task cards and unloads/releases loaded native model and active resources from RAM.
  * **Individual Card Removal:** Long-pressing any task card displays confirmation dialog to cancel task execution and remove view.

---

## 4. Software Engineering Methodology & Design Patterns

### Architectural Design Patterns
1. **Model-View-ViewModel (MVVM)**:
   * Decouples UI rendering from business logic. UI components observe `LiveData` emitted by ViewModels.
2. **Single Source of Truth (SSOT) & Unidirectional Data Flow (UDF)**:
   * Every piece of application state has a single, authoritative owner in the Data or Service layer. State changes flow downward from `Repository/Service` -> `ViewModel` -> `UI`, while user actions trigger events upward from `UI` -> `ViewModel` -> `Repository/Service`.
   * **Domain SSOT Authorities in Beep**:
     * **Application Settings & User Preferences**: `SettingsManager` (backed by `SharedPreferences` / `EncryptedSharedPreferences`) is the SSOT for configuration and `isBareState`. `MainViewModel` exposes these as reactive `LiveData` streams. The UI must observe these streams rather than storing mutable duplicate fields.
     * **Model Catalog & Downloaded Artifacts**: `ModelRepository` is the SSOT for available model metadata, OCI/Direct remote endpoints, SHA-1 checksum verification, and local file status.
     * **Active Tasks & Execution Engine State**: `WhisperService` and `TranscriptionTaskViewModel` act as the SSOT for transcription task progress and execution status.
     * **Transcription History & File Artifacts**: Storage Utilities / History Repositories serve as the SSOT for persisted audio recordings and generated transcription outputs.
     * **Global Bare State & Playback UX**: When in `isBareState`, `AudioRecordDialogFragment` uses native `MediaPlayer` to support full audio recording and playback previews without requiring AI transcription engines. Saving a recording in Bare state creates a task card with status `TaskStatus.MODEL_MISSING` ("Save Task" action), enabling future transcription once an engine becomes available.
3. **Singleton Pattern**:
   * Applied to `WhisperService` and `LocalWhisper` to guarantee single-instance control over heavy native C++ memory resources and prevent concurrent native access conflicts.
4. **Repository Pattern**:
   * Encapsulates model management, dual-source downloading (`DIRECT_URL` and `GOOGLE_DRIVE`), SHA-1 verification, corruption recovery, and storage maintenance inside `ModelRepository`, completely decoupling remote host protocols and file system operations from presentation ViewModels.
5. **Worker Pattern (Command Pattern)**:
   * `TranscriptionWorker` wraps execution logic in an isolated, resumable command managed by Android `WorkManager`.

---

### Hybrid Parallel-Preparation & Sequential-Execution Architecture (Global State Machine & Execution Queue)

To maximize system throughput, maintain visual UI responsiveness, and guarantee hardware resource stability (preventing CPU/SIMD starvation, RAM/VRAM exhaustion, and audio hardware contention), **Beep implements a two-stage hybrid processing pipeline**:

1. **Parallel Stage (Media Ingestion & Audio Preparation)**: Non-16kHz audio, video files, and shared media URIs are ingested, stream-copied, and converted to 16kHz mono PCM `.wav` format asynchronously and **in parallel** on background threads (`ExecutorService` thread pool via [`SharedMediaImporter`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/SharedMediaImporter.java) and [`AudioConverter`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/AudioConverter.java)). Multiple files can be imported and converted simultaneously without blocking each other or delaying UI actions.
2. **Sequential Stage (Inference & Resource Execution Queue)**: Once audio preparation completes, transcription tasks enter a **serialized execution queue** managed by Android `WorkManager` ([`TranscriptionWorker`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionWorker.java)) and thread locks ([`WhisperService`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/WhisperService.java), [`LocalWhisper`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/single/LocalWhisper.java) native C++ JNI synchronization, and `GeminiService`). Heavy native C++ SIMD inference, cloud API calls, and live microphone capture ([`PcmWavRecorder`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/PcmWavRecorder.java)) execute serially to prevent hardware resource contention, memory bounds violations (OOM), and microphone audio buffer starvation.

---

#### 1. Core State Machine Model
Application execution is governed by a global Single Source of Truth (SSOT) 3-state machine (`AppExecutionState`) maintained in [`MainViewModel`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/MainViewModel.java) via [`AppExecutionStateTracker`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/AppExecutionStateTracker.java) and enforced across the UI, [`SharedMediaImporter`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/SharedMediaImporter.java), and [`WhisperService`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/WhisperService.java):

```
                    (User starts / pauses recording)
               ┌──────────────┐          ┌──────────┐
               │  RECORDING   │ ◄──────► │   IDLE   │
               └──────────────┘          └────┬─────┘
                                              │ ▲
       (Shared URI preparation starts         │ │ (All preparations & transcriptions
        OR background transcription runs)     │ │  complete or cancel)
                                              ▼ │
                                       ┌──────────────┐
                                       │ TRANSCRIBING │
                                       └──────────────┘
```

#### 2. Pipeline Stages & Execution Contracts
* **Stage 1: Asynchronous Parallel Preparation Pipeline:**
  * Media files shared or selected via `handleSharedUri` are dispatched to [`SharedMediaImporter`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/SharedMediaImporter.java)'s background thread pool (`ExecutorService`).
  * File copying, format validation ([`WavHeaderValidator`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/WavHeaderValidator.java)), and `MediaCodec` audio extraction ([`AudioConverter`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/utils/AudioConverter.java)) run concurrently for all incoming media items.
  * Active in-flight preparations are reference-counted via `activeSharedUriPreparations` in [`AppExecutionStateTracker`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/AppExecutionStateTracker.java), setting `AppExecutionState.TRANSCRIBING` and elevating global progress visibility reactively without waiting for prior conversions to finish.
* **Stage 2: Serialized Inference & Hardware Queue:**
  * Upon completion of audio preparation, [`MainViewModel`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/MainViewModel.java) passes the prepared 16kHz mono `.wav` file to [`TaskExecutionCoordinator`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/TaskExecutionCoordinator.java) and enqueues execution in [`WorkManager`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionWorker.java).
  * Native C++ Whisper GGML inference locks execution on `LocalWhisper.INSTANCE` native context, serializing model load and matrix operations across tasks.
* **Mutual Exclusion Principles & Guardrails:**
  * **Recording Guardrail:** Toolbar **Record Audio** and [`PcmWavRecorder`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/audio/PcmWavRecorder.java) capture cannot be started while transcription inference or file preparation is active (`AppExecutionState.TRANSCRIBING`).
  * **Transcription Guardrail:** New shared URI preparations or transcription executions are blocked or queued while live microphone audio capture is active (`AppExecutionState.RECORDING`) in [`AudioRecordDialogFragment`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/dialogs/AudioRecordDialogFragment.java).
  * **Offline Model Immutability Guardrail:** Changing or switching offline models is strictly prohibited while an offline transaction is active (`TaskRepository.hasRunningOfflineTask() == true` or `WhisperService.isBusy() == true`) or a share event is active in offline mode (`!settingsManager.isGeminiSelected()` with active shared URI preparation or pending shared model task). Attempting to switch offline models under these active states is blocked across [`ModelPickerAndDownloader`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/ModelPickerAndDownloader.java), [`ModelDownloadManager`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/ModelDownloadManager.java), and [`SettingsViewModel`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/SettingsViewModel.java), and a Toast notifies the user that changing offline models is not allowed.
  * **Configuration Immutability Guardrail:** Whenever `MainViewModel.isExecutionBusy` is `true` (`AppExecutionState != IDLE` or `TaskRepository.hasRunningTask() == true`), all engine and system configuration parameters in [`SettingsManager`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/SettingsManager.java) (mode, offline/online model selection, Gemini API key, audio language, summary/timeout/vibration/auto-copy options, UI locale, tutorial reset) and model file mutations in [`ModelDownloadManager`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/ModelDownloadManager.java) are locked at both the UI layer ([`MainActivity`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/MainActivity.java) & configuration dialogs) and [`SettingsViewModel`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/SettingsViewModel.java). Pure presentation controls (task sorting, card expand/collapse, read-only audio playback, and Resend with the current locked model) remain available. Because configuration cannot drift mid-batch, [`NativeWhisperExecutor`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/NativeWhisperExecutor.java) executes without re-querying `SettingsManager`, [`TaskUiStateCoordinator`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/ui/TaskUiStateCoordinator.java) observes only `TaskRepository` and sort order, and API keys remain exclusively inside `EncryptedSharedPreferences` rather than WorkManager SQLite `Data`.

---

### Concurrency & Threading Strategy

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as MainActivity / UI
    participant VM as MainViewModel
    participant SMI as SharedMediaImporter
    participant Exec as ExecutorService
    participant WM as WorkManager / TranscriptionWorker
    participant WS as WhisperService
    participant LW as LocalWhisper / JNI
    participant GS as GeminiService / TranscribeWithGeminiUseCase
    participant Gemini as Google Gemini AI SDK

    User->>UI: Select / Share Multiple Audio Files
    UI->>VM: handleSharedUri(uri)
    VM->>SMI: importUri(uri, autoTranscribe=true)
    SMI->>VM: onImportStarting() -> AppExecutionStateTracker.beginSharedUriPreparation()
    par Parallel Media Preparation Pipeline (ExecutorService Thread Pool)
        SMI->>Exec: Submit copy & convert task (Parallel Execution)
        Exec->>Exec: copyUriToSharedDir() & AudioConverter.convertToWav()
    end
    Exec-->>SMI: Preparation finished -> onPrepared(preparedFile)
    SMI->>VM: startTranscriptionTask(preparedFile)
    VM->>WM: Enqueue WorkManager OneTimeWorkRequest(TranscriptionWorker)
    note over WM,WS: Serial Execution Queue (WorkManager & Native / API Synchronization Locks)
    alt Offline Mode (KEY_USE_GEMINI = false)
        WM->>WS: doWork() -> transcribeSample()
        WS->>WS: Read 16kHz PCM WAV buffer
        WS->>LW: init(Context) & transcribeDataWithTime() (Synchronized Lock)
        LW->>JNI: Call JNI WhisperLib.fullTranscribe()
        loop Processing Audio Segments
            JNI-->>LW: Native Callback: onProgress(percent) & onNewSegment(text)
            LW-->>WS: Forward progress updates
            WS-->>WM: setProgressAsync(progress_msg)
            WM-->>VM: WorkInfo LiveData Observer update
            VM-->>UI: Update UI Progress & Live Text
        end
        JNI-->>LW: Native transcription complete
        LW-->>WS: Return complete text result
    else Online Mode (KEY_USE_GEMINI = true)
        WM->>WS: doWork() -> transcribeWithGemini()
        WS->>GS: Delegate to TranscribeWithGeminiUseCase.execute()
        GS->>Gemini: Phase 1: Transcribe Audio (gemini_prompt.txt) via ChatFutures
        Gemini-->>GS: Return transcription response
        GS->>Gemini: Phase 2: Generate Summary (gemini_summary_prompt.txt) via ChatFutures
        Gemini-->>GS: Return summary response
        GS->>GS: Build JSON {"Transcription": "...", "Summary": "..."}
    end
    WS-->>WM: Complete future / callback
    WM->>TR: TaskRepository.updateTaskResult(taskKey, SUCCEEDED, result)
    TR-->>VM: LiveData<List<TaskEntry>> update (SSOT)
    VM-->>UI: Display Structured Result (displayTaskResult: Collapsible Summary & Transcription)
```

* **Main Thread Protection**: All heavy file I/O, audio decoding, checksum calculations, and native inference are strictly offloaded from the UI main thread using `ExecutorService` thread pools and `WorkManager` background threads.
* **UI Dispatching**: Main thread updates are explicitly handled using `HandlerCompat.createAsync(Looper.getMainLooper())` or `LiveData.postValue()`.
* **Native Memory Management**: `App.onTrimMemory()` triggers `WhisperService.release()` when system memory is low and no active transcriptions are running.

### Class Threading, Concurrency & Singleton Architecture Matrix

| Package & Class Name | Threading Model | Singleton Status / Scope | Architectural Role | Statefulness | Synchronization / Thread Guarantee |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`il.co.bensavit.beep.MainActivity`** | Main Thread (UI Thread) | Not a Singleton (Activity) | Presentation View / UI Host | Stateful | Main Looper / ViewBinding |
| **`il.co.bensavit.beep.MainViewModel`** | Main Thread (State Owner) | ViewModel-Scoped (Activity) | Presentation ViewModel / UI State Facade | Stateful | Main Thread / MediatorLiveData |
| **`il.co.bensavit.beep.TaskExecutionCoordinator`** | Main Thread / Thread-Safe | ViewModel-Scoped (MainViewModel) | Task Execution Orchestrator | Stateful | Synchronized lifecycle & `TaskExecutionConfig` enqueuing |
| **`il.co.bensavit.beep.TranscriptionTaskViewModel`** | Main Thread (State Owner) | ViewModel-Scoped (Task) | WorkManager Request Builder | Stateless | Pure static WorkManager request helper |
| **`il.co.bensavit.beep.TaskStateListener`** | Main Thread / Callback | N/A (Interface) | Task Execution Event Callback Interface | Stateless | Main Looper callback |
| **`il.co.bensavit.beep.app.App`** | Multiple Threads | Application Singleton | Application Host & Executor Pool | Stateful | Android Application lifecycle |
| **`il.co.bensavit.beep.audio.AudioPreparer`** | Background Thread | Not a Singleton (Helper) | Audio Converter & Cache Helper | Stateless | Background Executor |
| **`il.co.bensavit.beep.audio.PcmWavRecorder`** | Main + Capture Thread | Not a Singleton (Recorder) | Direct 16kHz PCM WAV Recorder | Stateful | Synchronized lifecycle lock & atomics |
| **`il.co.bensavit.beep.bean.WhisperSegment`** | Thread-Safe / Data | Not a Singleton (Data Model) | Audio Segment Data Model with Confidence Colors | Immutable | Read-only value object |
| **`il.co.bensavit.beep.bean.WhisperToken`** | Thread-Safe / Data | Not a Singleton (Data Model) | Audio Token Data Model with Confidence Color Hex | Immutable | Read-only value object |
| **`il.co.bensavit.beep.data.TaskExecutionConfig`** | Thread-Safe / Immutable | Not a Singleton (Per-Task Snapshot) | Self-Contained Task Execution & Completion Config | Immutable | Final fields, JSON serialization & log redaction |
| **`il.co.bensavit.beep.data.TaskEntry`** | Main Thread / Guarded by Repository | Not a Singleton (Data Model) | Encrypted Task Data Entity | Stateful | Guarded by TaskRepository synchronized access |
| **`il.co.bensavit.beep.data.HistoryItem`** | Thread-Safe / Data | Not a Singleton (Data Model) | Audio File History Item | Immutable | Read-only value object |
| **`il.co.bensavit.beep.data.TaskStatus`** | Thread-Safe / Enum | N/A (Enum) | Task Execution State Enum | Immutable | Thread-safe JVM Enum |
| **`il.co.bensavit.beep.data.TaskRepository`** | Multiple Threads | Singleton (`getInstance()`) | Task Persistence Repository (SSOT) | Stateful | Synchronized methods, EncryptedPrefs & API key scrubbing |
| **`il.co.bensavit.beep.data.ModelDownloadManager`** | Main Thread / Thread-Safe | ViewModel-Scoped (MainViewModel) | Model Download & Deferred Native Load Manager | Stateful | LiveData progress & targeted `isModelInUse` guard |
| **`il.co.bensavit.beep.data.ModelRepository`** | Multiple Threads | Application-Scoped | Model Catalog & Download SSOT | Stateful | ExecutorService, CountDownLatch & deferred JNI init |
| **`il.co.bensavit.beep.services.engine.TranscriptionEngine`** | Background Thread | N/A (Strategy Interface) | SettingsManager-Free Engine Strategy | Stateless | Consumes per-task `TaskExecutionConfig` |
| **`il.co.bensavit.beep.services.engine.LocalWhisperEngine`** | Background Thread | Not a Singleton (Strategy) | Offline Whisper Engine Strategy | Stateless | Synchronized `LocalWhisper` model swap between tasks |
| **`il.co.bensavit.beep.services.engine.GeminiApiEngine`** | Background Thread | Not a Singleton (Strategy) | Online Gemini Engine Strategy | Stateless | Forwards per-task key, model & summary override |
| **`il.co.bensavit.beep.data.SettingsManager`** | Multiple Threads | Application-Scoped | Encrypted User Preferences SSOT | Stateful | EncryptedSharedPreferences thread-safe |
| **`il.co.bensavit.beep.services.WhisperService`** | Multiple Threads | Singleton (`WhisperService.INSTANCE`) | Offline/Online Transcription Router | Stateful | Synchronized blocks & atomic state |
| **`il.co.bensavit.beep.services.GeminiService`** | Multiple Threads | Singleton (`GeminiService.INSTANCE`) | Cloud Gemini AI Facade | Stateful | Thread-safe delegation & futures |
| **`il.co.bensavit.beep.services.NativeWhisperExecutor`** | Background Thread | Not a Singleton (Task Executor) | Native C++ Whisper Inference Runner | Stateful | Background Executor & OS Thread Priority |
| **`il.co.bensavit.beep.services.ServiceUtils`** | Thread-Safe / Utility | N/A (Utility Class) | Service Layer Helper | Stateless | Pure static functions |
| **`il.co.bensavit.beep.services.TranscriptionCallback`** | Thread-Safe / Callback | N/A (Interface) | Transcription Event Callback | Stateless | Interface contract |
| **`il.co.bensavit.beep.services.TranscriptionRequestTracker`** | Multiple Threads | Not a Singleton (Manager) | Task ID & Cancellation Tracker | Stateful | ConcurrentHashMap & AtomicInteger |
| **`il.co.bensavit.beep.services.TranscriptionResultFormatter`** | Thread-Safe / Functional | N/A (Utility Class) | Result Text Formatter | Stateless | Pure static functional helpers |
| **`il.co.bensavit.beep.services.TranscriptionWorker`** | Background Thread | Not a Singleton (Worker) | WorkManager Task Execution Worker | Stateful | Background Worker thread |
| **`il.co.bensavit.beep.services.gemini.GeminiApiClient`** | Multiple Threads | Singleton (Static Instance) | Gemini REST & Model Client | Stateful | AtomicReference & background futures |
| **`il.co.bensavit.beep.services.gemini.GeminiModelFallbackPolicy`** | Thread-Safe / Policy | Singleton (Static Instance) | Gemini Retry & Fallback Policy | Stateless | Pure functional evaluation |
| **`il.co.bensavit.beep.services.gemini.GeminiPromptRepository`** | Thread-Safe / Asset | Singleton (Static Instance) | Gemini Prompt Asset Manager | Stateful | In-memory prompt cache |
| **`il.co.bensavit.beep.services.gemini.GeminiRequestManager`** | Multiple Threads | Singleton (Static Instance) | Lock-Free Request & Cancel Tracker | Stateful | ConcurrentHashMap & ListenableFuture cancel |
| **`il.co.bensavit.beep.services.gemini.TranscribeWithGeminiUseCase`** | Background Thread | Singleton (Static Instance) | Gemini 2-Phase Pipeline UseCase | Stateless | ChatFutures background execution |
| **`il.co.bensavit.beep.single.LocalWhisper`** | Multiple Threads | Singleton (`LocalWhisper.INSTANCE`) | Native C++ Whisper Context Host | Stateful | Synchronized JNI context pointer (`long`) |
| **`il.co.bensavit.beep.workers.CleanupWorker`** | Background Thread | Not a Singleton (Worker) | WorkManager Cache Cleanup Worker | Stateful | Background Worker thread |
| **`il.co.bensavit.beep.ui.HistoryFilePicker`** | Main Thread (UI Thread) | Not a Singleton (BottomSheet) | Audio History File Picker UI | Stateful | Main Looper / BottomSheet UI |
| **`il.co.bensavit.beep.ui.ModelDownloadListAdapter`** | Main Thread (UI Thread) | Not a Singleton (Adapter) | Model Catalog List Adapter | Stateful | RecyclerView UI thread |
| **`il.co.bensavit.beep.ui.ModelPickerAndDownloader`** | Main Thread (UI Thread) | N/A (Utility Class) | Model Selection Dialog Controller | Stateless | Main Looper / Dialog UI |
| **`il.co.bensavit.beep.ui.TutorialManager`** | Main Thread (UI Thread) | Not a Singleton (Controller) | Material Onboarding Prompt Controller| Stateful | Main Looper / TapTargetSequence |
| **`il.co.bensavit.beep.ui.adapter.TaskActionListener`** | Main Thread / Callback | N/A (Interface) | Task UDF Action Callback Interface | Stateless | UI event contract |
| **`il.co.bensavit.beep.ui.adapter.TaskCardUiState`** | Thread-Safe / Data | Not a Singleton (Value Object) | Immutable Task Card UI State | Immutable | Read-only value object |
| **`il.co.bensavit.beep.ui.adapter.TaskCardUiStateMapper`** | Thread-Safe / Functional | N/A (Utility Class) | Pure Task UI State Projector & Payload Classifier | Stateless | Pure static functions |
| **`il.co.bensavit.beep.ui.adapter.TaskProgress`** | Thread-Safe / Data | Not a Singleton (Value Object) | Immutable Transient Task Progress Snapshot | Immutable | Read-only value object |
| **`il.co.bensavit.beep.ui.adapter.TaskProgressParser`** | Thread-Safe / Functional | N/A (Utility Class) | Pure WorkManager Progress Payload Parser | Stateless | Pure static functions |
| **`il.co.bensavit.beep.ui.adapter.TaskResultParser`** | Thread-Safe / Functional | N/A (Utility Class) | Pure Structured JSON / Plain Result Parser | Stateless | Pure static functions |
| **`il.co.bensavit.beep.ui.adapter.TranscriptionTaskAdapter`** | Main Thread (UI Thread) | Not a Singleton (Adapter) | Stateless Task Card RecyclerView Adapter | Stateful | AsyncListDiffer & granular payloads |
| **`il.co.bensavit.beep.ui.adapter.TranscriptionTaskViewHolder`** | Main Thread (UI Thread) | Not a Singleton (ViewHolder) | Stateless Task Card View Renderer | Stateless | Pure view binding & single-path animations |
| **`il.co.bensavit.beep.ui.anim.*`** | Main Thread (UI Thread) | Not a Singleton (Drawables) | Custom Drawables & Animators | Stateful | Canvas rendering on Main Thread |
| **`il.co.bensavit.beep.ui.dialogs.*`** | Main Thread (UI Thread) | Not a Singleton (Dialogs) | Modal UI Dialog Fragments | Stateful | Fragment lifecycle on Main Thread |
| **`il.co.bensavit.beep.utils.AssetUtils`** | Thread-Safe / Utility | N/A (Utility Class) | Asset Reader Helper | Stateless | Pure static functions |
| **`il.co.bensavit.beep.utils.AudioConverter`** | Background Thread | N/A (Utility Class) | MediaCodec PCM Audio Converter | Stateful | Background thread & OS thread priority |
| **`il.co.bensavit.beep.utils.DownloadManagerHelper`** | Thread-Safe / Utility | N/A (Utility Class) | System DownloadManager Helper | Stateless | Pure static functions |
| **`il.co.bensavit.beep.utils.DriveDownloadManagerHelper`** | Background Thread | N/A (Utility Class) | Google Drive Download Resolver | Stateless | HttpURLConnection background thread |
| **`il.co.bensavit.beep.utils.FileUtils`** | Thread-Safe / Utility | N/A (Utility Class) | File System Utilities | Stateless | Pure static functions |
| **`il.co.bensavit.beep.utils.InAppUpdateManager`** | Main Thread (UI Thread) | Not a Singleton (Manager) | Google Play App Update Manager | Stateful | Play Core AppUpdateManager |
| **`il.co.bensavit.beep.utils.Logger`** | Multiple Threads | Singleton (Static Log Buffer) | System Log Buffer & Observers | Stateful | CopyOnWriteArrayList & synchronized |
| **`il.co.bensavit.beep.utils.ModelUtils`** | Thread-Safe / Utility | N/A (Utility Class) | Model Name, Checksum & Format Helper| Stateless | Pure static functions |
| **`il.co.bensavit.beep.utils.StorageUtils`** | Thread-Safe / Utility | N/A (Utility Class) | App Storage Path Resolver | Stateless | Pure static functions |
| **`il.co.bensavit.beep.utils.TaskTimeoutScheduler`** | Multiple Threads | Singleton (`getInstance()`) | Task Timeout Monitor | Stateful | ScheduledExecutorService |
| **`il.co.bensavit.beep.utils.VibrationUtils`** | Main Thread / Utility | N/A (Utility Class) | Haptics & Vibration Utility | Stateless | System Vibrator service |
| **`il.co.bensavit.beep.utils.WavHeaderValidator`** | Thread-Safe / Functional | N/A (Utility Class) | Binary WAV Header Inspection | Stateless | Pure functional binary inspection |
| **`il.co.bensavit.beep.utils.WaveEncoder`** | Background Thread | N/A (Utility Class) | PCM to WAV Binary Encoder | Stateless | Off-main PCM array encoding |
| **`com.whispercpp.java.whisper.CpuInfo`** | Thread-Safe / Utility | Not a Singleton (Helper) | Hardware CPU Feature Detector | Stateful | Holds CPU info string lines |
| **`com.whispercpp.java.whisper.WhisperContext`** | Multiple Threads | Not a Singleton (Context) | Native C++ Context Handle (`long`) | Stateful | Synchronized native memory access |
| **`com.whispercpp.java.whisper.WhisperCpuConfig`** | Thread-Safe / Utility | N/A (Utility Class) | Native JNI Bridge / CPU Thread Configurator | Stateless | Pure static functions |
| **`com.whispercpp.java.whisper.WhisperLib`** | Multiple Threads | N/A (JNI Bridge) | Static JNI Native Library Wrapper | Stateful | Static `System.loadLibrary` & JNI |
| **`com.whispercpp.java.whisper.WhisperUtils`** | Thread-Safe / Utility | N/A (Utility Class) | Native Architecture Helper | Stateless | Pure static functions |

---

### Exception Safety, OOM Mitigation & Fault Tolerance

The application enforces strict exception safety and state synchronization guarantees across native JNI, background `WorkManager` tasks, and the presentation layer:

1. **WorkManager Terminal State Guarantee**:
   * [TranscriptionTaskViewModel](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/TranscriptionTaskViewModel.java) observes task state updates from `WorkManager`. By evaluating `workInfo.getState().isFinished()` (which evaluates to `true` for `SUCCEEDED`, `FAILED`, and `CANCELLED` states), task completion is strictly caught.

2. **Out Of Memory (OOM) Interception & Traps**:
   * **Worker Level**: [TranscriptionWorker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionWorker.java) explicitly traps `OutOfMemoryError` and generic `Throwable` exceptions during PCM audio decoding (`WaveEncoder`) or native buffer allocation, writing the failure state directly to [TaskRepository](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/TaskRepository.java) and returning `Result.failure(KEY_ERROR, "OUT_OF_MEMORY")`.
   * **Service Level**: [WhisperService](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/WhisperService.java) wraps execution callbacks with a `completed` state guard to prevent counter leaks, multiple callback dispatches, or underflow errors during decoding or Gemini API failures.
   * **UI Fallback Prompt**: When an `OUT_OF_MEMORY` error occurs, `MainActivity` displays a Snackbar offering a one-tap action to switch from local Whisper inference to cloud Gemini processing.

3. **Single Source of Truth (SSOT) & Single Responsibility Principle (SRP) (`TaskRepository`)**:
   * [TaskRepository](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/TaskRepository.java) acts as the sole, canonical source of truth for all `TaskEntry` items, strictly isolating disk storage, encryption, JSON serialization, and thread-safe CRUD operations.
   * Both `MainViewModel` and [TranscriptionWorker](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/services/TranscriptionWorker.java) mutate task state through `TaskRepository`. The UI binds directly to `TaskRepository.getTasksLiveData()`, maintaining a strict 1:1 state synchronization between the database and UI container at all times.

4. **Process Termination & Low Memory Killer (LMK) Resilience**:
   * `TaskRepository` loads and saves `TaskEntry` objects to disk using `EncryptedSharedPreferences` (`PREFS_NAME_TASKS_SECURE` / `beep_tasks_secure`) with automatic migration from legacy unencrypted SharedPreferences (`beep_tasks`). If the process is terminated by the Low Memory Killer (LMK) or user exit, task records—including their completion status, elapsed execution time, work ID, and transcription result text—persist. Upon app relaunch, `TaskRepository` automatically reconciles any task loaded in `RUNNING` status to `TaskStatus.FAILED` ("Process interrupted") so disk entries do not leak in an orphaned `RUNNING` state.

5. **Resource & Memory Leak Mitigation Contracts**:
   * **GeminiRequestManager Lifecycle**: When a request is cancelled via `cancelRequest`, `GeminiRequestManager` cancels active `ListenableFuture` items, interrupts worker tasks, disconnects `HttpURLConnection` instances, and atomically removes the `RequestHandle` from the active map so cancelled handles do not leak memory.
   * **WorkManager Appended Queue Policy**: `TranscriptionWorker` returns `Result.success()` for both successful completions and controlled error outcomes (writing the exact status to `TaskRepository`), ensuring that WorkManager's `ExistingWorkPolicy.APPEND_OR_REPLACE` unique queue policy does not cancel subsequent appended tasks in `beep_transcription_queue`.
   * **Cancellation Callback Guarantee**: `GeminiApiClient.fetchGeminiModels` guarantees delivery of cancellation error callbacks to `ActiveTrackingCallback` and `TranscriptionWorker` so that task latches are never left hanging on cancelled model resolution requests.

6. **Activity Configuration Change, Self-Contained Execution Config & Task Persistence (`TaskEntry` + `TaskExecutionConfig`)**:
   * **Self-Contained Task Snapshot**: Every `TaskEntry` owns an immutable [`TaskExecutionConfig`](file:///D:/Android/Projects/Beep/app/src/main/java/il/co/bensavit/beep/data/TaskExecutionConfig.java) snapshotted at enqueue/resend time (`useGemini`, `requestedModelName`, `language`, transient `geminiApiKey`, `includeSummary`, `timeoutMinutes`, `vibrateOnCompletion`, `autoCopyOnCompletion`). Once enqueued, `TranscriptionWorker`, `TranscriptionEngine` (`LocalWhisperEngine` & `GeminiApiEngine`), `NativeWhisperExecutor`, `TranscribeWithGeminiUseCase`, and completion hooks (`TaskUiStateCoordinator` auto-copy & `VibrationUtils.vibratePulse`) execute and complete with **zero runtime dependency on `SettingsManager`** (enforced by reflection contracts in `ArchitectureContractTest`).
   * **Encrypted Transient API Key Scrubbing**: Online tasks never place API keys into WorkManager SQLite `Data`. Instead, `TaskRepository` persists `executionConfig.geminiApiKey` **only** while `status == RUNNING` and **only** when backed by `EncryptedSharedPreferences` (`beep_tasks_secure`), never in unencrypted fallback storage. As soon as a task reaches a terminal state (`SUCCEEDED`, `FAILED`, `CANCELLED`) or is reconciled on disk reload, `TaskExecutionConfig.withoutApiKey()` scrubs the key to `null` before persisting. `TaskExecutionConfig.toString()` explicitly redacts `geminiApiKey`.
   * **Deferred Native `WhisperContext` Loading & Card-Only Scoping**: Downloading or selecting an offline model mid-run or from a card-scoped flow (`applyToGlobalSettings = false`) verifies/downloads the `.bin` file on disk with `initializeNativeContext = false` so the running native `WhisperContext` is never released prematurely; `LocalWhisperEngine` swaps models cleanly between serial queue tasks. Card-level flows (**Resend → Choose Model & Resend**, **`MODEL_MISSING` card setup**, and single-file image/audio setup in `AudioRecordDialogFragment`) mutate only the target card's `TaskExecutionConfig` and never overwrite global `SettingsManager` mode/model defaults.
   * **Re-binding on Recreation**: Because `MainViewModel` and `TaskExecutionCoordinator` survive Activity recreation and observe `TaskRepository` (SSOT), running tasks automatically re-attach their WorkManager observers on launch/recreation and project into `taskUiItems` without ViewHolder involvement.
   * **Collapsible State Persistence**: Collapsing or expanding individual summary or transcription sections dispatches atomic toggles (`toggleSummaryExpanded`, `toggleTranscriptionExpanded`, `toggleCardExpanded`) to `TaskRepository`, flowing back down via `PAYLOAD_EXPANSION_CHANGED` to animate once in `TranscriptionTaskViewHolder.bindExpansion`.
   * **Explicit Removal Lifecycle**: Tasks remain persisted on disk and displayed in the task container until explicitly removed by the user (via long-press card removal or the "Clear All" action).
   * **Single-Event Scroll Hygiene**: One-shot `newlyAddedTaskKey` LiveData is cleared via `consumeNewlyAddedTaskKey()` immediately upon consumption and applied inside `ListAdapter.submitList`'s `commitCallback` so scrolling never races with background DiffUtil.

7. **WorkManager Cancellation & Teardown Pipeline**:
   * **Atomic Teardown**: When `TaskExecutionCoordinator.removeTask(taskKey)` is called, the coordinator looks up the `TaskEntry` by `taskKey` to obtain its WorkManager `workId`. If present, it executes `WorkManager.getInstance(appContext).cancelWorkById(uuid)` to cancel the background job before deleting the entry from `TaskRepository`.
   * **Worker Early Abort**: In `TranscriptionWorker.doWork()`, the worker validates that `TaskRepository.getInstance().getTask(taskKey) != null` before beginning heavy PCM decoding or engine execution. If the task entry was removed while queued in WorkManager, the worker aborts immediately and releases resources.
   * **Engine Interrupt**: WorkManager cancellation triggers `TranscriptionWorker.onStopped()`, which invokes `cancelActiveRequest()`. This cancels native Whisper C++ JNI inference via `WhisperService.INSTANCE.cancelRequest(requestId)` or aborts active Gemini API network calls.

8. **Offline Model Pre-Warming & Idle Evacuation Lifecycle**:
   * **Lifecycle Integration**: `MainViewModel` initialization, `MainActivity.onResume()`, and mode toggle actions (`setMode(false)`) invoke `MainViewModel.preWarmOfflineModel()`.
   * **SSOT & Background Execution**: `MainViewModel` guards against active model downloads/imports and offline transactions before delegating to `ModelInitializer.preInitLocalModel()`, which coalesces concurrent calls and validates SSOT prerequisites (`SettingsManager.isGeminiSelected() == false`, non-blank model verified via `ModelRepository.verifyModel()`) off the main UI thread via `App.getExecutorService()` before calling `LocalWhisper.setModelPath()` and `LocalWhisper.init()`.
   * **Idle Evacuation**: Upon native initialization, `LocalWhisper.init()` automatically schedules an idle unload timer (`DEFAULT_IDLE_TIMEOUT_MS = 180_000L` / 3 minutes) when `activeTaskCount == 0`. Returning to the foreground while the target model is already initialized refreshes the idle timer via `LocalWhisper.scheduleIdleUnload()`. When no transcription tasks execute for 3 minutes, `LocalWhisper` releases the native C++ `WhisperContext` to reclaim memory. Returning to the Activity or toggling back to offline mode automatically triggers pre-warming.

---

## 5. Build System & Optimization Matrix

### Native Build Configuration (`app/build.gradle` & `CMakeLists.txt`)
* **NDK Toolchain**: Version `27.0.12077973` with CMake integration.
* **Flexible Page Sizes**: Native CMake compiled with `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` (ensuring compatibility with 16KB page size Android devices).
* **Debug Optimization Safeguard**: Debug AGP builds explicitly inject `-DCMAKE_BUILD_TYPE=Release` into CMake arguments to prevent severe performance drops during native execution in development.
* **Target Architectures**: `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`.

---

## 6. Security, Privacy & Compliance Analysis

1. **Privacy-First Data Protection**:
   * Local transcription operates entirely on-device. Audio data is not uploaded or stored remotely when using local GGML models.
2. **API Key Security**:
   * Gemini API keys are configured via user input dialogs and saved in private app `SharedPreferences`.
3. **Automated Cache Hygiene**:
   * Shared files and temporary decoded WAV audio streams are automatically purged every 24 hours by `CleanupWorker`.

---

## 7. Architectural Recommendations & Future Enhancements

* **UI Framework Migration**: Migrate XML layout views and ViewBinding to **Jetpack Compose** for improved UI modularity and state reactive rendering.
* **Dependency Injection**: Introduce **Hilt** or **Koin** to replace manual singleton references (`WhisperService.INSTANCE`, `LocalWhisper.INSTANCE`) with clean constructor injection.
* **Coroutines & Flow**: Migrate `LiveData`, `CompletableFuture`, and `Handler` callbacks to **Kotlin Coroutines** and **StateFlow/SharedFlow** for simplified structured concurrency.

---
*Document generated for project **wait for Beep!***
