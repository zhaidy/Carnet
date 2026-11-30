package com.personal.carnet.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.carnet.ai.Assistant
import com.personal.carnet.ai.Screenshot
import com.personal.carnet.ai.ScreenshotPayment
import com.personal.carnet.ai.Sentence
import com.personal.carnet.auto.AutoConfig
import com.personal.carnet.auto.AutoRecorder
import com.personal.carnet.auto.AutoSettings
import com.personal.carnet.data.Account
import com.personal.carnet.sync.BookSync
import com.personal.carnet.sync.SyncStatus
import com.personal.carnet.data.Entry
import com.personal.carnet.data.EntryFactory
import com.personal.carnet.data.EntryKind
import com.personal.carnet.data.Ledger
import com.personal.carnet.data.Payer
import com.personal.carnet.data.RecurringRule
import com.personal.carnet.data.Repository
import com.personal.carnet.domain.Currency
import com.personal.carnet.domain.FxRate
import com.personal.carnet.domain.Occurrence
import com.personal.carnet.domain.Snapshot
import com.personal.carnet.update.UpdateChecker
import com.personal.carnet.update.UpdateInfo
import com.personal.carnet.importer.AccountChoice
import com.personal.carnet.importer.ImportException
import com.personal.carnet.importer.ImportOutcome
import com.personal.carnet.importer.ImportedRow
import com.personal.carnet.importer.ParsedSheet
import com.personal.carnet.importer.SheetReader
import com.personal.carnet.importer.SuishoujiImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 检查更新到哪一步了 */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** 导入走到哪一步了 */
sealed interface ImportState {
    data object Idle : ImportState
    data object Reading : ImportState
    data class Preview(val fileName: String, val sheet: ParsedSheet) : ImportState
    data object Importing : ImportState
    data class Done(val outcome: ImportOutcome) : ImportState
    data class Failed(val message: String) : ImportState
}

class MainViewModel(
    private val repo: Repository,
    private val updater: UpdateChecker,
    private val auto: AutoSettings,
    private val assistant: Assistant,
    private val recorder: AutoRecorder,
    private val sync: BookSync,
) : ViewModel() {

    val syncAvailable: Boolean get() = sync.available
    val syncStatus: StateFlow<Map<Long, SyncStatus>> get() = sync.status

    /** 返回邀请码；出错抛 [SyncException]，提示可以直接给人看 */
    suspend fun invite(ledger: Ledger): String = sync.invite(ledger)

    suspend fun join(code: String): Ledger = sync.join(code)

    fun leaveSync(ledger: Ledger) = viewModelScope.launch { sync.leave(ledger) }


    val autoConfig: StateFlow<AutoConfig> get() = auto.config
    val claudeReady: Boolean get() = assistant.configured

    fun setWalletEnabled(on: Boolean) = auto.setWalletEnabled(on)
    fun setCard(last4: String, accountId: Long) = auto.setCard(last4, accountId)
    fun setDefaultAccount(id: Long) = auto.setDefaultAccount(id)
    fun setAutoLedger(id: Long) = auto.setLedger(id)
    fun setClaude(key: String, model: String) = auto.setClaude(key, model)

    /** 设置页里贴一条通知试试：只认，不记账 */
    suspend fun tryNotification(title: String, text: String): AutoRecorder.Result =
        recorder.handle(title, text, System.currentTimeMillis(), record = false)

    suspend fun pingClaude(): String = assistant.ping()

    /** 一句话记账 */
    suspend fun understand(sentence: String, ledgers: List<String>, accounts: List<String>): Sentence =
        assistant.understand(sentence, ledgers, accounts)

    /** 截图记账：认出图里的每一笔；改过分类的商家用记住的分类 */
    suspend fun readScreenshot(bytes: ByteArray, accounts: List<String>): List<ScreenshotPayment> {
        val image = kotlinx.coroutines.withContext(Dispatchers.Default) { Screenshot.prepare(bytes) }
        return assistant.readScreenshot(image, accounts).map { p ->
            val remembered = if (!p.income && p.note.isNotBlank()) auto.merchantCategory(p.note) else null
            if (remembered != null) p.copy(category = remembered) else p
        }
    }

    fun shareAuto(entryId: Long) = viewModelScope.launch {
        repo.moveToSharedLedger(entryId)
        auto.removeRecent(entryId)
    }

    fun undoAuto(entryId: Long) = viewModelScope.launch {
        repo.deleteEntry(entryId)
        auto.removeRecent(entryId)
    }

    fun keepAuto(entryId: Long) = auto.removeRecent(entryId)


    val snapshot: StateFlow<Snapshot?> = repo.snapshot.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val defaultRate: StateFlow<FxRate> get() = repo.defaultRate

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update.asStateFlow()

    val currentBuild: Long get() = updater.currentBuild()

    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val import: StateFlow<ImportState> = _import.asStateFlow()

    fun readImport(bytes: ByteArray, fileName: String) {
        _import.value = ImportState.Reading
        viewModelScope.launch(Dispatchers.Default) {
            _import.value = try {
                val sheet = SuishoujiImport.parse(SheetReader.read(bytes))
                if (sheet.rows.isEmpty()) ImportState.Failed("表里没有能导入的账") else ImportState.Preview(fileName, sheet)
            } catch (e: ImportException) {
                ImportState.Failed(e.message ?: "读不了这个表")
            } catch (e: Exception) {
                ImportState.Failed("读不了这个表：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun runImport(rows: List<ImportedRow>, choices: Map<String, AccountChoice>, ledgerId: Long, settled: Boolean) {
        _import.value = ImportState.Importing
        viewModelScope.launch {
            _import.value = try {
                ImportState.Done(repo.importRows(rows, choices, ledgerId, settled))
            } catch (e: Exception) {
                ImportState.Failed("导入失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun resetImport() {
        _import.value = ImportState.Idle
    }

    init {
        viewModelScope.launch {
            repo.seedIfEmpty()
            repo.processDue()
        }
        viewModelScope.launch { updater.cleanup() }
        // 打开时悄悄查一次，有新版就在总览顶上提示
        checkUpdate(quiet = true)
    }

    /** 回到前台时：到日子的固定收支记上 */
    fun onResume() = viewModelScope.launch { repo.processDue() }

    /** 记一笔；editing 不是 null 时是改那一笔 */
    fun saveSpending(
        kind: EntryKind,
        ledger: Ledger,
        account: Account?,
        payer: Payer,
        category: String,
        note: String,
        amountCents: Long,
        currency: Currency,
        rate: FxRate,
        timeMillis: Long = System.currentTimeMillis(),
        editing: Entry? = null,
        herCents: Long? = null,
    ) {
        val entry = EntryFactory.spending(kind, ledger, account, payer, category, note, amountCents, currency, rate, timeMillis, herCents)
        save(entry, editing)
        // 改了分类就记住「这个商家 → 这个分类」，下次自动记账直接用
        if (editing != null && editing.category != category && kind == EntryKind.EXPENSE) {
            val merchant = editing.note.removePrefix("退款 · ").trim()
            if (merchant.isNotEmpty()) auto.rememberMerchant(merchant, category)
        }
    }

    fun saveTransfer(
        from: Account, to: Account, fromCents: Long, toCents: Long, rate: FxRate?, note: String,
        timeMillis: Long = System.currentTimeMillis(), editing: Entry? = null,
    ) {
        val entry = EntryFactory.transfer(from, to, fromCents, toCents, rate, note, timeMillis, editing?.category ?: "transfer")
        save(entry, editing)
    }

    private fun save(entry: Entry, editing: Entry?) = viewModelScope.launch {
        if (editing == null) repo.addEntry(entry) else repo.updateEntry(entry.copy(id = editing.id, syncId = editing.syncId))
    }

    fun deleteEntry(id: Long) = viewModelScope.launch { repo.deleteEntry(id) }

    fun addAccount(account: Account) = viewModelScope.launch { repo.addAccount(account) }

    fun updateAccount(account: Account) = viewModelScope.launch { repo.updateAccount(account) }

    suspend fun accountInUse(id: Long): Boolean = repo.accountInUse(id)

    suspend fun deleteAccount(id: Long): Boolean = repo.deleteAccount(id)

    fun updateLedger(ledger: Ledger) = viewModelScope.launch {
        repo.updateLedger(ledger)
        repo.processDue()
    }

    suspend fun ledgerDeleteBlock(id: Long): String? = repo.ledgerDeleteBlock(id)

    suspend fun entriesInLedger(id: Long): Int = repo.entriesInLedger(id)

    suspend fun deleteLedger(id: Long): Boolean = repo.deleteLedger(id)

    fun updateRule(rule: RecurringRule) = viewModelScope.launch {
        repo.updateRule(rule)
        repo.processDue()
    }

    fun addLedger(ledger: Ledger) = viewModelScope.launch { repo.addLedger(ledger) }

    fun moveSettlement(id: Long, date: java.time.LocalDate) = viewModelScope.launch { repo.moveSettlement(id, date) }

    fun settleUntil(ledgerId: Long, date: java.time.LocalDate) = viewModelScope.launch { repo.settleUntil(ledgerId, date) }

    fun undoSettlement(id: Long) = viewModelScope.launch { repo.undoSettlement(id) }

    suspend fun recordSettlementMoney(settlementId: Long, accountId: Long, note: String): Boolean =
        repo.recordSettlementMoney(settlementId, accountId, note)

    fun settle(ledgerId: Long, cents: Long, accountId: Long? = null, note: String = "两清") =
        viewModelScope.launch { repo.settle(ledgerId, cents, accountId, note) }

    fun setDefaultRate(rate: FxRate) = repo.setDefaultRate(rate)

    fun addRule(rule: RecurringRule) = viewModelScope.launch {
        repo.addRule(rule)
        repo.processDue()
    }

    fun setRuleActive(rule: RecurringRule, active: Boolean) = viewModelScope.launch { repo.setRuleActive(rule, active) }

    fun deleteRule(id: Long) = viewModelScope.launch { repo.deleteRule(id) }

    fun confirm(occurrence: Occurrence) = viewModelScope.launch { repo.confirm(occurrence) }

    fun skip(occurrence: Occurrence) = viewModelScope.launch { repo.skip(occurrence) }

    fun checkUpdate(quiet: Boolean = false) {
        if (_update.value is UpdateState.Checking || _update.value is UpdateState.Downloading) return
        _update.value = UpdateState.Checking
        viewModelScope.launch {
            _update.value = try {
                updater.check()?.let { UpdateState.Available(it) } ?: UpdateState.Latest
            } catch (e: Exception) {
                if (quiet) UpdateState.Idle else UpdateState.Failed("检查更新失败：${e.message ?: "网络出错"}")
            }
        }
    }

    fun installUpdate(info: UpdateInfo) {
        if (_update.value is UpdateState.Downloading) return
        _update.value = UpdateState.Downloading(info, 0f)
        viewModelScope.launch {
            try {
                val file = updater.download(info) { p -> _update.value = UpdateState.Downloading(info, p) }
                val started = updater.install(file)
                // 没授权「安装未知应用」时先去授权，回来再点一次
                _update.value = if (started) UpdateState.Available(info) else UpdateState.Failed("先允许 Carnet 安装应用，再点一次更新")
            } catch (e: Exception) {
                _update.value = UpdateState.Failed("下载失败：${e.message ?: "网络出错"}")
            }
        }
    }

    fun dismissUpdate() {
        _update.value = UpdateState.Idle
    }
}
