package com.opencode.android.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * In-app localization: exactly two languages by design (EN + ru-RU), so a typed object pair
 * behind a CompositionLocal is simpler than Android resources — instant switching, no activity
 * recreation, no resource plumbing. Model capability lines (ctx/MTok badges) stay untranslated:
 * they are tech shorthand shared by both audiences.
 */
interface Strings {
    // Wizard chrome
    val back: String
    val next: String
    val start: String

    // Welcome
    val welcomeTitle: String
    val welcomeBody1: String
    val welcomeBody2: String

    // Storage step
    val storageTitle: String
    val storageBody: String
    val storageGranted: String
    val storageGrant: String

    // Folder step
    val folderTitle: String
    val folderBody: String
    val folderPathLabel: String
    val folderCreateError: String

    // Provider step
    val apiTitle: String
    val useZenLabel: String
    val useOwnLabel: String
    val zenBody: String
    val zenGetKey: String
    val providerLabel: String
    val modelLabel: String
    val zenKeyLabel: String
    val apiKeyLabel: String
    val keyStorageNote: String

    // Main screen
    val noFolderSelected: String
    val providerSettings: String
    fun installing(files: Int): String
    val agentStopped: String
    val startAgent: String
    val agentStarting: String
    val openChat: String
    val warmOpenHint: String
    fun agentActive(hostPort: String): String
    val stopAgent: String
    val agentFailed: String
    val retry: String
    val retryDeep: String
    val lastLogLines: String
    val copyDiagnostics: String
    val copiedToClipboard: String

    // Settings
    val settingsTitle: String
    val projectFolder: String
    val notSet: String
    val changeFolder: String
    fun restartingIn(path: String): String
    fun restartedNote(path: String): String
    val aiProvider: String
    val modelListHint: String
    val saveCredentials: String
    val savedRestartNote: String
    val stopAgentNow: String
    val languageTitle: String
    val languageNote: String

    // Chat
    val completeWizardFirst: String
    val chatPrefix: String
    val statusConnecting: String
    val statusReady: String
    val statusStarting: String
    val statusFailedShort: String
    val statusQueued: String
    fun connectFailed(msg: String?): String
    fun modelGone(oldModel: String, newModel: String): String
    val sessionsMenu: String
    val newSession: String
    val untitled: String
    val askAnything: String
    val comingNext: String
    val folderChipLabel: String
    val rootAllFiles: String
    val modelChipLabel: String
    val defaultModel: String
    val modelsRecheck: String
    val effortChipLabel: String
    val attachFile: String
    val commandsLabel: String
    val chooseFile: String
    val agentWorking: String
    val noReplyHint: String
    /** A turn the server ended with an error: the model/provider's own reason. */
    fun turnError(reason: String): String
    /** Server is auto-retrying a failing model call. */
    fun turnRetrying(attempt: Int, reason: String): String
    val closeViewer: String
    val discuss: String
    fun discussPrompt(fileName: String): String
    fun couldNotOpen(ref: String, lookedIn: String): String
    // Stop / delete / quote / files / model-save (usage-feedback iteration)
    val stopTurn: String
    val leaveBusyTitle: String
    val leaveBusyText: String
    val leaveKeepRunning: String
    val turnStopped: String
    val deleteSession: String
    fun filesChip(count: Int): String
    val quoteButton: String
    val stuckWarning: String
    val saveModel: String
    val saveModelHint: String
    val modelSaved: String

    // Folder browser
    val chooseProjectFolder: String
    val noSubfolders: String
    val cancel: String
    val useThisFolder: String

    // Foreground-service notification
    val notifTitle: String
    fun notifRunningIn(folderName: String): String
    val notifStop: String
}

object EnStrings : Strings {
    override val back = "← Back"
    override val next = "Next →"
    override val start = "Start"

    override val welcomeTitle = "🤖 OpenCode for Android"
    override val welcomeBody1 = "Your AI coding agent. Works with local files, runs entirely on this device."
    override val welcomeBody2 = "Setup takes four short steps: storage access, project folder, AI provider key, start."

    override val storageTitle = "Step 2 of 4: Storage"
    override val storageBody = "The agent needs access to your documents to read and write project files."
    override val storageGranted = "✅ Storage access granted"
    override val storageGrant = "Grant storage access"

    override val folderTitle = "Step 3 of 4: Project Folder"
    override val folderBody = "The agent will work inside this folder (created if missing):"
    override val folderPathLabel = "Folder path"
    override val folderCreateError = "Cannot create folder — check the path and storage permission."

    override val apiTitle = "Step 4 of 4: AI Provider"
    override val useZenLabel = "Use OpenCode Zen (free models)"
    override val useOwnLabel = "Use my own API key"
    override val zenBody = "Free hosted models, no credit card. Get a key (opens browser), then paste it below."
    override val zenGetKey = "Get a free Zen key ↗"
    override val providerLabel = "Provider"
    override val modelLabel = "Model"
    override val zenKeyLabel = "OpenCode Zen API key"
    override val apiKeyLabel = "API key"
    override val keyStorageNote = "The key is stored only inside the agent's private storage (auth.json, chmod 600)."

    override val noFolderSelected = "no folder selected"
    override val providerSettings = "⚙ Settings"
    override fun installing(files: Int) = "Installing agent environment… ($files files)"
    override val agentStopped = "⚪ Agent stopped"
    override val startAgent = "Start Agent"
    override val agentStarting = "Starting agent server… (up to ~30 s on older devices)"
    override val openChat = "Open Chat"
    override val warmOpenHint = "You can already pick a session and type — a sent message goes out as soon as the agent is ready."
    override fun agentActive(hostPort: String) = "🔵 Active — $hostPort"
    override val stopAgent = "Stop Agent"
    override val agentFailed = "🔴 Agent failed to start"
    override val retry = "Retry"
    override val retryDeep = "Retry with deep trace (diagnostics)"
    override val lastLogLines = "Diagnostics (screenshot or copy this):"
    override val copyDiagnostics = "Copy diagnostics"
    override val copiedToClipboard = "Copied to clipboard"

    override val settingsTitle = "Settings"
    override val projectFolder = "Project folder"
    override val notSet = "(not set)"
    override val changeFolder = "Change folder…"
    override fun restartingIn(path: String) = "Restarting agent in $path…"
    override fun restartedNote(path: String) =
        "Agent restarting in $path (existing sessions keep pointing at the old folder's files)"
    override val aiProvider = "AI provider"
    override val modelListHint = "Start the agent to load the live model list; or type a model id."
    override val saveCredentials = "Save credentials"
    override val savedRestartNote = "Saved. Restart the agent (Stop → Start) to apply the new provider."
    override val stopAgentNow = "Stop agent now"
    override val languageTitle = "Language / Язык"
    override val languageNote = "The agent will also answer in the selected language. The agent restarts to apply."

    override val completeWizardFirst = "Complete the setup wizard first."
    override val chatPrefix = "Chat"
    override val statusConnecting = "Connecting…"
    override val statusReady = "Ready"
    override val statusStarting = "Starting agent…"
    override val statusFailedShort = "Agent failed — Retry on the main screen"
    override val statusQueued = "Starting agent — your message is queued"
    override fun connectFailed(msg: String?) = "Connect failed: $msg"
    override fun modelGone(oldModel: String, newModel: String) =
        "Model '$oldModel' no longer offered — switched to $newModel"
    override val sessionsMenu = "Sessions ▾"
    override val newSession = "＋ New session"
    override val untitled = "(untitled)"
    override val askAnything = "Ask anything…"
    override val comingNext = "effort · +file · /commands — coming next"
    override val folderChipLabel = "📁 Folder:"
    override val rootAllFiles = "(root — all files)"
    override val modelChipLabel = "Model:"
    override val defaultModel = "(default)"
    override val modelsRecheck = "🔄 Check which models work"
    override val effortChipLabel = "Effort:"
    override val attachFile = "📎 Attach file"
    override val commandsLabel = "/ commands"
    override val chooseFile = "Choose a file"
    override val agentWorking = "Agent is working…"
    override val noReplyHint = "(no reply — the turn may have failed; tap your message to resend)"
    override fun turnError(reason: String) = "⚠️ Model error: $reason\n(pick another model or tap your message to resend)"
    override fun turnRetrying(attempt: Int, reason: String) = "Retry #$attempt — $reason"
    override val closeViewer = "✕ Close"
    override val discuss = "Discuss ▸"
    override fun discussPrompt(fileName: String) = "Read the file `$fileName` and let's discuss it: "
    override fun couldNotOpen(ref: String, lookedIn: String) =
        "*Could not open `$ref`.*\n\nLooked in:\n$lookedIn"
    override val stopTurn = "■ Stop"
    override val leaveBusyTitle = "The agent is still working"
    override val leaveBusyText = "Keep it running in the background? The answer keeps being prepared while the agent is running — come back to the chat to see it."
    override val leaveKeepRunning = "Keep in background"
    override val turnStopped = "⏹ Stopped."
    override val deleteSession = "🗑"
    override fun filesChip(count: Int) = "📄 Files ($count)"
    override val quoteButton = "❝ Quote"
    override val stuckWarning = "Still working — no response for a while. Stop?"
    override val saveModel = "Save as default model"
    override val saveModelHint = "Switching the default model doesn't require the API key."
    override val modelSaved = "Model saved — restarting agent…"

    override val chooseProjectFolder = "Choose project folder"
    override val noSubfolders = "(no subfolders)"
    override val cancel = "✕ Cancel"
    override val useThisFolder = "Use this folder"

    override val notifTitle = "OpenCode Agent"
    override fun notifRunningIn(folderName: String) = "Running in $folderName"
    override val notifStop = "Stop"
}

object RuStrings : Strings {
    override val back = "← Назад"
    override val next = "Далее →"
    override val start = "Начать"

    override val welcomeTitle = "🤖 OpenCode для Android"
    override val welcomeBody1 = "Ваш ИИ-агент. Работает с локальными файлами, полностью на этом устройстве."
    override val welcomeBody2 = "Настройка — четыре коротких шага: доступ к памяти, папка проекта, ключ ИИ-провайдера, запуск."

    override val storageTitle = "Шаг 2 из 4: Память"
    override val storageBody = "Агенту нужен доступ к документам, чтобы читать и изменять файлы проекта."
    override val storageGranted = "✅ Доступ к памяти получен"
    override val storageGrant = "Разрешить доступ к памяти"

    override val folderTitle = "Шаг 3 из 4: Папка проекта"
    override val folderBody = "Агент будет работать внутри этой папки (будет создана, если её нет):"
    override val folderPathLabel = "Путь к папке"
    override val folderCreateError = "Не удалось создать папку — проверьте путь и доступ к памяти."

    override val apiTitle = "Шаг 4 из 4: ИИ-провайдер"
    override val useZenLabel = "OpenCode Zen (бесплатные модели)"
    override val useOwnLabel = "Свой API-ключ"
    override val zenBody = "Бесплатные модели, без банковской карты. Получите ключ (откроется браузер) и вставьте его ниже."
    override val zenGetKey = "Получить бесплатный ключ Zen ↗"
    override val providerLabel = "Провайдер"
    override val modelLabel = "Модель"
    override val zenKeyLabel = "API-ключ OpenCode Zen"
    override val apiKeyLabel = "API-ключ"
    override val keyStorageNote = "Ключ хранится только в закрытом хранилище агента (auth.json, chmod 600)."

    override val noFolderSelected = "папка не выбрана"
    override val providerSettings = "⚙ Настройки"
    override fun installing(files: Int) = "Установка окружения агента… ($files файлов)"
    override val agentStopped = "⚪ Агент остановлен"
    override val startAgent = "Запустить агента"
    override val agentStarting = "Запуск сервера агента… (до ~30 с на старых устройствах)"
    override val openChat = "Открыть чат"
    override val warmOpenHint = "Уже можно выбрать сессию и печатать — сообщение отправится, как только агент будет готов."
    override fun agentActive(hostPort: String) = "🔵 Работает — $hostPort"
    override val stopAgent = "Остановить агента"
    override val agentFailed = "🔴 Агент не запустился"
    override val retry = "Повторить"
    override val retryDeep = "Повтор с трассировкой (диагностика)"
    override val lastLogLines = "Диагностика (сделайте скриншот или скопируйте):"
    override val copyDiagnostics = "Скопировать диагностику"
    override val copiedToClipboard = "Скопировано в буфер обмена"

    override val settingsTitle = "Настройки"
    override val projectFolder = "Папка проекта"
    override val notSet = "(не задана)"
    override val changeFolder = "Сменить папку…"
    override fun restartingIn(path: String) = "Перезапуск агента в $path…"
    override fun restartedNote(path: String) =
        "Агент перезапускается в $path (старые сессии останутся привязаны к файлам прежней папки)"
    override val aiProvider = "ИИ-провайдер"
    override val modelListHint = "Запустите агента, чтобы загрузить список моделей; или введите id модели."
    override val saveCredentials = "Сохранить ключ"
    override val savedRestartNote = "Сохранено. Перезапустите агента (Стоп → Старт), чтобы применить нового провайдера."
    override val stopAgentNow = "Остановить агента"
    override val languageTitle = "Язык / Language"
    override val languageNote = "Агент тоже будет отвечать на выбранном языке. Для применения агент перезапустится."

    override val completeWizardFirst = "Сначала завершите мастер настройки."
    override val chatPrefix = "Чат"
    override val statusConnecting = "Подключение…"
    override val statusReady = "Готов"
    override val statusStarting = "Запуск агента…"
    override val statusFailedShort = "Агент не запустился — повторите на главном экране"
    override val statusQueued = "Агент запускается — сообщение в очереди"
    override fun connectFailed(msg: String?) = "Ошибка подключения: $msg"
    override fun modelGone(oldModel: String, newModel: String) =
        "Модель «$oldModel» больше недоступна — выбрана $newModel"
    override val sessionsMenu = "Сессии ▾"
    override val newSession = "＋ Новая сессия"
    override val untitled = "(без названия)"
    override val askAnything = "Спросите что угодно…"
    override val comingNext = "effort · +файл · /команды — скоро"
    override val folderChipLabel = "📁 Папка:"
    override val rootAllFiles = "(корень — все файлы)"
    override val modelChipLabel = "Модель:"
    override val defaultModel = "(по умолчанию)"
    override val modelsRecheck = "🔄 Проверить, какие модели работают"
    override val effortChipLabel = "Усилие:"
    override val attachFile = "📎 Прикрепить файл"
    override val commandsLabel = "/ команды"
    override val chooseFile = "Выберите файл"
    override val agentWorking = "Агент работает…"
    override val noReplyHint = "(нет ответа — ход мог завершиться ошибкой; нажмите на своё сообщение, чтобы отправить его снова)"
    override fun turnError(reason: String) = "⚠️ Ошибка модели: $reason\n(выберите другую модель или нажмите на своё сообщение, чтобы отправить снова)"
    override fun turnRetrying(attempt: Int, reason: String) = "Повтор #$attempt — $reason"
    override val closeViewer = "✕ Закрыть"
    override val discuss = "Обсудить ▸"
    override fun discussPrompt(fileName: String) = "Прочитай файл `$fileName`, давай обсудим его: "
    override fun couldNotOpen(ref: String, lookedIn: String) =
        "*Не удалось открыть `$ref`.*\n\nИскали в:\n$lookedIn"
    override val stopTurn = "■ Стоп"
    override val leaveBusyTitle = "Агент ещё работает"
    override val leaveBusyText = "Оставить его работать в фоне? Ответ продолжит готовиться, пока агент запущен, — вернитесь в чат, чтобы его увидеть."
    override val leaveKeepRunning = "Оставить в фоне"
    override val turnStopped = "⏹ Остановлено."
    override val deleteSession = "🗑"
    override fun filesChip(count: Int) = "📄 Файлы ($count)"
    override val quoteButton = "❝ Цитата"
    override val stuckWarning = "Всё ещё работает — ответа давно нет. Остановить?"
    override val saveModel = "Сохранить как модель по умолчанию"
    override val saveModelHint = "Смена модели по умолчанию не требует API-ключа."
    override val modelSaved = "Модель сохранена — перезапуск агента…"

    override val chooseProjectFolder = "Выберите папку проекта"
    override val noSubfolders = "(нет подпапок)"
    override val cancel = "✕ Отмена"
    override val useThisFolder = "Выбрать эту папку"

    override val notifTitle = "Агент OpenCode"
    override fun notifRunningIn(folderName: String) = "Работает в $folderName"
    override val notifStop = "Стоп"
}

val LocalStrings = staticCompositionLocalOf<Strings> { EnStrings }

fun stringsFor(language: String): Strings = if (language == "ru") RuStrings else EnStrings
