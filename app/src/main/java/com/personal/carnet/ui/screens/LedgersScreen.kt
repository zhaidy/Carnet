package com.personal.carnet.ui.screens

import com.personal.carnet.ui.Partner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.carnet.data.SettleMode
import com.personal.carnet.domain.LedgerView
import com.personal.carnet.domain.MainCurrency
import com.personal.carnet.domain.Money
import com.personal.carnet.domain.Snapshot
import com.personal.carnet.domain.Split
import com.personal.carnet.ui.IconPaths
import com.personal.carnet.ui.components.Avatar
import com.personal.carnet.ui.components.CtaButton
import com.personal.carnet.ui.components.Label
import com.personal.carnet.ui.components.LocalToast
import com.personal.carnet.ui.components.PillButton
import com.personal.carnet.ui.components.ScreenHeader
import com.personal.carnet.ui.components.Strong
import com.personal.carnet.ui.epochDayText
import com.personal.carnet.ui.glass.Palette
import com.personal.carnet.ui.glass.CoupleDroplets
import com.personal.carnet.ui.glass.glass
import com.personal.carnet.ui.glass.glassControl
import com.personal.carnet.ui.glass.holo
import com.personal.carnet.ui.glass.jelly
import com.personal.carnet.ui.shortDate
import com.personal.carnet.ui.MainViewModel
import com.personal.carnet.ui.components.GlassCard
import com.personal.carnet.ui.components.GlassField
import com.personal.carnet.sync.SyncException
import com.personal.carnet.sync.SyncStatus
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun LedgersScreen(
    snapshot: Snapshot, vm: MainViewModel, onNewLedger: () -> Unit, onSettle: (LedgerView, Long?) -> Unit,
    onEdit: (LedgerView) -> Unit = {}, onOpenBills: (LedgerView) -> Unit = {},
) {
    var confirming by rememberSaveable { mutableStateOf<Long?>(null) }
    var joining by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val status by vm.syncStatus.collectAsState()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader("账本") {
                PillButton("加入", onClick = { joining = !joining })
                PillButton("新建", IconPaths.PLUS, onClick = onNewLedger)
            }
        }
        if (joining) {
            item {
                GlassCard(padding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Strong("用${Partner.name}给的邀请码加入")
                        GlassField(code, { code = it.uppercase() }, "6 位邀请码", Modifier.fillMaxWidth(), fontSize = 18.sp)
                        CtaButton("加入") {
                            scope.launch {
                                try {
                                    val ledger = vm.join(code)
                                    toast.show("加入了「${ledger.name}」，账会自动同步过来")
                                    joining = false
                                    code = ""
                                } catch (e: SyncException) {
                                    toast.show(e.message ?: "加入失败")
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().holo(RoundedCornerShape(28.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("我这个月一共花了", weight = FontWeight.SemiBold)
                Strong(Money.format(snapshot.monthMySpendingCents, MainCurrency), size = 28.sp)
                Label("个人账本 + 共用账本里你那一份；谁多垫了钱，会算进净资产。", size = 12.sp, weight = FontWeight.Medium)
            }
        }
        items(snapshot.ledgers, key = { it.ledger.id }) { view ->
            LedgerCard(
                view = view,
                syncAvailable = vm.syncAvailable,
                syncStatus = status[view.ledger.id],
                onInvite = {
                    scope.launch {
                        try {
                            val c = vm.invite(view.ledger)
                            toast.show("邀请码 $c，让${Partner.name}在 Carnet 的账本页点「加入」")
                        } catch (e: SyncException) {
                            toast.show(e.message ?: "邀请失败")
                        }
                    }
                },
                onEdit = { onEdit(view) },
                onOpenBills = { onOpenBills(view) },
                onMoveSettlement = { date ->
                    val last = view.lastSettlement
                    if (last != null) vm.moveSettlement(last.id, date) else vm.settleUntil(view.ledger.id, date)
                    toast.show("改好了：两清算到 ${date.monthValue}/${date.dayOfMonth}，之后的账重新算")
                },
                onUndoSettlement = {
                    view.lastSettlement?.let { vm.undoSettlement(it.id) }
                    toast.show("撤销了这次两清")
                },
                onRecordMoney = { accountId ->
                    val last = view.lastSettlement
                    if (last != null) scope.launch {
                        val who = Partner.name
                        val ok = vm.recordSettlementMoney(
                            last.id, accountId,
                            (if (last.cents > 0) "${who}补的钱" else "补给$who") + " · ${view.ledger.name}两清",
                        )
                        toast.show(if (ok) "补记好了，账户和净资产都对上了" else "这次两清的钱已经记过了，没有重复记")
                    }
                },
                confirming = confirming == view.ledger.id,
                onAskSettle = { confirming = view.ledger.id },
                onCancel = { confirming = null },
                accounts = snapshot.accounts.map { it.account }.filter { it.type != com.personal.carnet.data.AccountType.CREDIT },
                onConfirm = { accountId ->
                    onSettle(view, accountId)
                    confirming = null
                    toast.show("「${view.ledger.name}」两清啦")
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerCard(
    view: LedgerView,
    syncAvailable: Boolean,
    syncStatus: SyncStatus?,
    onInvite: () -> Unit,
    onEdit: () -> Unit,
    onOpenBills: () -> Unit,
    onMoveSettlement: (LocalDate) -> Unit,
    onUndoSettlement: () -> Unit,
    onRecordMoney: (Long) -> Unit,
    confirming: Boolean,
    onAskSettle: () -> Unit,
    onCancel: () -> Unit,
    accounts: List<com.personal.carnet.data.Account>,
    onConfirm: (Long?) -> Unit,
) {
    val l = view.ledger
    var settleOpen by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val last = view.lastSettlement
    val lastDate = last?.let { Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.systemDefault()).toLocalDate() }
    if (picking) {
        val initial = lastDate ?: LocalDate.now().withDayOfMonth(1).minusMonths(1).minusDays(1)
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onMoveSettlement(LocalDate.ofEpochDay(it / 86_400_000L)) }
                    picking = false
                    settleOpen = false
                }) { Text("好") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.jelly(onClick = onEdit), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (l.shared) {
                Box(Modifier.size(width = 54.dp, height = 34.dp)) {
                    Avatar("我", her = false)
                    Box(Modifier.padding(start = 22.dp)) { Avatar(Partner.initial, her = true, ring = true) }
                }
            } else {
                Avatar("我", her = false, size = 40.dp)
            }
            Column(Modifier.weight(1f)) {
                Strong(l.name, size = 16.sp)
                val currency = l.currency?.label ?: "混币，按新币统计"
                val settle = if (!l.shared) "只有你" else when (l.settleMode) {
                    SettleMode.MONTHLY -> if (l.settleDay == 31) "每月月底结" else "每月 ${l.settleDay} 号结"
                    SettleMode.DATE -> l.settleEpochDay?.let { epochDayText(it) + " 结一次" } ?: "选日期结"
                    SettleMode.MANUAL -> "想结就结"
                }
                val fixed = l.herFixedCents
                val split = if (!l.shared) "" else when {
                    fixed != null -> "${Partner.name}每笔出 " + Money.format(fixed, view.currency)
                    l.myPercent == 50 -> "平分"
                    else -> "你 ${l.myPercent}%"
                } + " · "
                Label("$split$settle · $currency", size = 12.sp, weight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Strong(Money.format(view.periodCents, view.currency), size = 16.sp)
                Label(if (l.shared) "上次两清以来" else "这个月", size = 11.sp)
            }
        }
        if (l.shared) {
            // 两滴水珠：谁多垫了谁那颗更饱满；两清了融成一颗
            val half = (view.periodCents / 2).coerceAtLeast(1)
            CoupleDroplets(
                lean = view.balanceCents.toFloat() / maxOf(half, kotlin.math.abs(view.balanceCents)),
                settled = view.balanceCents == 0L,
                me = "我",
                her = Partner.initial,
                description = Split.describe(view.balanceCents, view.currency, Partner.name),
            )
            Row(
                Modifier.fillMaxWidth().glassControl(RoundedCornerShape(18.dp)).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Strong(Split.describe(view.balanceCents, view.currency, Partner.name), size = 14.sp, color = if (view.balanceCents > 0) Palette.Rose else Palette.Ink)
                    if (lastDate == null && view.periodCents > 0 && !confirming) {
                        Row(
                            Modifier.jelly { picking = true }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Label("以前结过？设两清到哪天", size = 11.sp, weight = FontWeight.SemiBold, color = Palette.Violet)
                        }
                    }
                    if (lastDate != null) {
                        Row(
                            Modifier.jelly { settleOpen = !settleOpen }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Label("上次两清 " + dateLabel(lastDate), size = 11.sp)
                            Label("改", size = 11.sp, weight = FontWeight.SemiBold, color = Palette.Violet)
                        }
                    }
                }
                if (view.periodCents > 0 && !confirming) {
                    Box(Modifier.glassControl().jelly(onClick = onAskSettle).padding(horizontal = 14.dp, vertical = 9.dp)) {
                        Strong("结算", size = 13.sp, color = Palette.Violet)
                    }
                }
            }
            if (settleOpen && lastDate != null) {
                val monthEnd = LocalDate.now().withDayOfMonth(1).minusDays(1)
                Column(
                    Modifier.fillMaxWidth().glassControl(RoundedCornerShape(18.dp)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Strong("上次两清算到 ${dateLabel(lastDate)}", size = 14.sp)
                    Label("这天之前（含这天）的账算两清了；改早一点，后面的账就重新算进这次要结的。", size = 12.sp, weight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (lastDate != monthEnd) {
                            SmallButton("改到上月底 ${monthEnd.monthValue}/${monthEnd.dayOfMonth}", Palette.Violet, Modifier.weight(1f)) {
                                onMoveSettlement(monthEnd)
                                settleOpen = false
                            }
                        }
                        SmallButton("选日期", Palette.Ink, Modifier.weight(1f)) { picking = true }
                    }
                    if (last != null && last.cents != 0L && accounts.isNotEmpty()) {
                        var moneyAccount by rememberSaveable(l.id) {
                            mutableStateOf((accounts.firstOrNull { it.currency == view.currency } ?: accounts.first()).id)
                        }
                        val incoming = last.cents > 0
                        Label("两清时的钱没记进账户？补在这里：", size = 12.sp, weight = FontWeight.Medium)
                        com.personal.carnet.ui.components.ChipRow(
                            accounts.map { it.id to (it.name + " " + it.currency.symbol) },
                            moneyAccount,
                            if (incoming) "进哪里" else "从哪付",
                        ) { moneyAccount = it }
                        SmallButton(
                            (if (incoming) "补记收到 " else "补记付出 ") + Money.format(kotlin.math.abs(last.cents), view.currency),
                            Palette.Violet, Modifier.fillMaxWidth(),
                        ) {
                            onRecordMoney(moneyAccount)
                            settleOpen = false
                        }
                        Label("不算收入也不算花销；已经记过的不会重复记。", size = 11.sp, weight = FontWeight.Medium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("撤销这次两清", Palette.Rose, Modifier.weight(1f)) {
                            onUndoSettlement()
                            settleOpen = false
                        }
                        SmallButton("算了", Palette.Ink, Modifier.weight(1f)) { settleOpen = false }
                    }
                }
            }
            val syncCode = l.syncCode
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    when {
                        syncCode != null -> {
                            Label("和${Partner.name}同步中 · 邀请码 $syncCode" + (syncStatus?.members?.let { " · $it 台手机" } ?: ""), size = 12.sp, weight = FontWeight.SemiBold, color = Palette.Violet)
                            syncStatus?.uploading?.let { Label("正在上传 $it 笔，新的先传；Carnet 开着就会一直传", size = 11.sp, weight = FontWeight.Medium) }
                            syncStatus?.error?.let { Label(it, size = 11.sp, color = Palette.Rose) }
                        }
                        syncAvailable -> Label("还没和${Partner.name}同步：${Partner.name}那边看不到这些账", size = 12.sp, weight = FontWeight.Medium)
                        else -> Label("这个版本还没接上 Firebase，暂时不能和${Partner.name}同步", size = 12.sp, weight = FontWeight.Medium)
                    }
                }
                if (syncCode == null && syncAvailable) {
                    Box(Modifier.glassControl().jelly(onClick = onInvite).padding(horizontal = 14.dp, vertical = 9.dp)) {
                        Strong("邀请${Partner.name}", size = 13.sp, color = Palette.Violet)
                    }
                }
            }
            if (confirming) {
                // 补的钱进 / 出哪个账户：默认第一个和账本同币种的储蓄卡、钱包；选「不记」就只两清
                val c = view.currency
                var moneyAccount by rememberSaveable(l.id) {
                    mutableStateOf((accounts.firstOrNull { it.currency == c } ?: accounts.firstOrNull())?.id ?: -1L)
                }
                Label("补好了就点两清，这之前的账就不再算了。", size = 12.sp, weight = FontWeight.Medium)
                if (view.balanceCents != 0L && accounts.isNotEmpty()) {
                    com.personal.carnet.ui.components.ChipRow(
                        accounts.map { it.id to (it.name + " " + it.currency.symbol) } + (-1L to "不记"),
                        moneyAccount,
                        if (view.balanceCents > 0) "进哪里" else "从哪付",
                    ) { moneyAccount = it }
                    Label(
                        if (moneyAccount == -1L) "只两清，不动账户；净资产会" + (if (view.balanceCents > 0) "少 " else "多 ") +
                            Money.format(kotlin.math.abs(view.balanceCents), c) + "，钱的进出之后可以在「上次两清 · 改」里补记"
                        else (if (view.balanceCents > 0) "${Partner.name}补的 " else "补给${Partner.name}的 ") +
                            Money.format(kotlin.math.abs(view.balanceCents), c) +
                            (if (view.balanceCents > 0) " 记进" else " 从") + "「" + (accounts.firstOrNull { it.id == moneyAccount }?.name ?: "") + "」" +
                            (if (view.balanceCents > 0) "" else "扣") + "，不算收入也不算花销，净资产不变",
                        size = 11.sp, weight = FontWeight.Medium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { CtaButton("补好了，两清", onClick = { onConfirm(moneyAccount.takeIf { it != -1L }) }) }
                    Box(
                        Modifier.weight(1f).glassControl(RoundedCornerShape(22.dp)).jelly(onClick = onCancel).padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) { Strong("先不结", size = 15.sp, color = Color(0xFF1F1640)) }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().glassControl(RoundedCornerShape(16.dp)).jelly(onClick = onOpenBills).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Strong("看这个账本的账单", size = 13.sp, color = Palette.Violet, modifier = Modifier.weight(1f))
            com.personal.carnet.ui.LineIcon(IconPaths.CHEVRON_RIGHT, Palette.Violet, size = 16.dp, width = 2.2f)
        }
    }
}

private fun dateLabel(date: LocalDate): String =
    if (date.year == LocalDate.now().year) "${date.monthValue}/${date.dayOfMonth}" else "${date.year}/${date.monthValue}/${date.dayOfMonth}"

@Composable
private fun SmallButton(text: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.glassControl(RoundedCornerShape(14.dp)).jelly(onClick = onClick).padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Strong(text, size = 13.sp, color = color) }
}
