package com.example.assistant

/**
 * Step-by-step domain UI playbooks for trading platforms and messaging flows.
 * Prevents hallucinated button names and supplies exact navigation steps in both
 * chat/voice responses and live Screen Helper guidance.
 */
object AppUiFlowGuide {

    data class UiFlowPlaybook(
        val id: String,
        val displayName: String,
        val keywords: List<String>,
        val steps: List<String>
    )

    val playbooks: List<UiFlowPlaybook> = listOf(
        UiFlowPlaybook(
            id = "thinkorswim_order_ticket",
            displayName = "Thinkorswim Order Ticket & Active Trader",
            keywords = listOf("thinkorswim", "tos", "order ticket", "active trader", "td ameritrade", "schwab", "option chain", "trade tab"),
            steps = listOf(
                "1. Top Ticker Bar: Search the symbol, then confirm Bid/Ask spread and session.",
                "2. Trade Tab -> All Products (Equities/Futures/FX) or Option Chain -> expand Expiration -> tap Ask to Buy / Bid to Sell.",
                "3. Order Entry / Order Editor Bar (bottom): Set Side (BUY/SELL), Quantity (+ / -), Order Type (LMT, MKT, STP, STP LMT, TRAIL), Limit Price, and Time-in-Force (DAY or GTC / EXT).",
                "4. Bracket / OCO (if needed): Tap the Gear or Advanced Order menu -> pick 1st Triggers OCO to attach Stop Loss and Take Profit simultaneously.",
                "5. Review & Send: Tap Confirm and Send -> verify Buying Power Effect, Max Loss, and Break-Even before tapping Send.",
                "6. Active Trader (Charts -> right sidebar 'Active Trader'): Toggle Auto-Send ONLY after setting a Bracket Template (TRG w/ bracket) so single-click ladder fills attach SL/TP automatically."
            )
        ),
        UiFlowPlaybook(
            id = "ibkr_tws_layout",
            displayName = "Interactive Brokers (IBKR TWS & Mobile)",
            keywords = listOf("ibkr", "tws", "interactive brokers", "trader workstation", "mosaic", "classic tws", "order preset", "booktrader"),
            steps = listOf(
                "1. Switch Mode (TWS desktop): Bottom tabs toggle Mosaic (docked Watchlist + Chart + Order Entry + Portfolio) vs Classic TWS (spreadsheet quote monitor).",
                "2. Mosaic Order Entry Panel: Click symbol row in Watchlist -> Order Entry auto-links by color group (top-right chain icon on each window).",
                "3. Order Parameters: Select BUY/SELL, Quantity (shares or USD Cash Qty toggle), Order Type (LMT, MKT, STP, MIDPRICE, ADAPTIVE), Price, and TIF (DAY, GTC, Outside RTH checkbox).",
                "4. Attach Bracket / Stop: Expand 'Attach' -> choose Bracket Order (Profit Taker LMT + Stop Loss STP) before clicking Submit.",
                "5. Confirm Ticket: Review Order Preview (Estimated Commission, Margin Impact, Equity with Loan) -> click Transmit (or Override & Transmit on price/size warnings).",
                "6. Layout Lock & Workspaces (TWS): Click the Green Lock icon top-right to drag/resize panels, add Window -> BookTrader / OptionTrader / Risk Navigator, then Lock again and File -> Save Settings."
            )
        ),
        UiFlowPlaybook(
            id = "tradingview_chart_alert_share",
            displayName = "TradingView Chart, Indicators, Pine & Snapshot",
            keywords = listOf("tradingview", "pine script", "pinescript", "pine editor", "chart", "eur/usd", "eurusd", "timeframe", "indicator"),
            steps = listOf(
                "1. Symbol Lookup: Tap the top-left ticker pill (or type directly on desktop) to enter symbol & broker feed (e.g. FX:EURUSD or OANDA:EURUSD).",
                "2. Timeframe & Indicators: Set timeframe pill (1m, 5m, 15m, 1H, 4H, 1D), tap '+' / Indicators to add studies or My Scripts.",
                "3. Pine Script Editor (bottom tab on web/desktop): Paste script, verify `//@version=5` or `//@version=6`, click 'Save' then 'Add to chart'; check the console for red runtime/compile errors.",
                "4. Snapshot / Screenshot: Tap Camera icon (top-right toolbar) or use device Screenshot -> Save chart image or Copy link -> Share to Telegram/WhatsApp."
            )
        ),
        UiFlowPlaybook(
            id = "metatrader_order",
            displayName = "MetaTrader 4 / MetaTrader 5 (MT4/MT5)",
            keywords = listOf("metatrader", "mt4", "mt5"),
            steps = listOf(
                "1. Quotes Tab: Tap pair (e.g. EURUSD) -> Open Chart to inspect levels or New Order directly.",
                "2. Chart Toolbar: '+' crosshairs measures pips/bars; 'f' opens Indicators; top-right document+'+' opens New Order ticket.",
                "3. New Order Ticket: Choose Market Execution or Pending (Buy/Sell Limit/Stop), set Lot Size (0.01 = micro), Stop Loss price (left field), Take Profit price (right field), then tap Buy/Sell."
            )
        ),
        UiFlowPlaybook(
            id = "telegram_whatsapp_share",
            displayName = "Telegram / WhatsApp Send & Screenshot Share",
            keywords = listOf("telegram", "whatsapp", "screenshot", "send to", "share to"),
            steps = listOf(
                "1. Capture screen: Ensure target chart/window is visible on screen, then trigger Screenshot / Share.",
                "2. Select Destination App: Pick Telegram or WhatsApp in Android Sharesheet (or open target chat directly).",
                "3. Pick Recipient Chat/Group -> optionally type caption -> tap Send button cleanly."
            )
        )
    )

    fun findMatchingPlaybooks(prompt: String, foregroundPackageOrText: String = ""): List<UiFlowPlaybook> {
        val combined = "$prompt\n$foregroundPackageOrText".lowercase()
        return playbooks.filter { pb ->
            pb.keywords.any { kw -> combined.contains(kw) }
        }
    }

    fun formatContextForModel(prompt: String, foregroundPackageOrText: String = ""): String {
        val matches = findMatchingPlaybooks(prompt, foregroundPackageOrText)
        if (matches.isEmpty()) return ""
        return buildString {
            appendLine("APP-SPECIFIC UI PLAYBOOKS (use exact step names & verify carefully):")
            matches.take(2).forEach { pb ->
                appendLine("[${pb.displayName}]")
                pb.steps.forEach { appendLine("  $it") }
            }
        }.trim()
    }

    fun formatGuidedVoiceSummary(appOrScreenText: String): String? {
        val match = findMatchingPlaybooks(appOrScreenText, appOrScreenText).firstOrNull() ?: return null
        return "Here's the step-by-step ${match.displayName} flow, Sir: " +
            match.steps.take(4).joinToString(" ")
    }
}
