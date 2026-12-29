package com.icar03.localvoice

import android.view.Gravity
import android.view.View
import android.widget.ImageView
import com.icar03.localvoice.ui.*

internal enum class SponsorChannel(val title: String, val app: String, val qr: Int, val icon: Int) {
    WECHAT("微信赞赏", "微信", R.drawable.sponsor_qr, R.drawable.ic_wechat),
    ALIPAY("支付宝支持", "支付宝", R.drawable.sponsor_alipay_qr, R.drawable.ic_alipay),
}

internal fun MainActivity.sponsorPage(): View {
    val body = column().apply { clipChildren = false }
    body.put(label("支持 iCAR 智语持续维护", 22, bold = true))
    body.put(label("完全免费开源、无广告、无功能限制。您的每一份支持都将用于长期适配 iCAR 车机与社区维护。",
        bodySp, Ink.muted), gap = 12)
    val tags = BadgeFlow(this)
    for (text in listOf("公益开源", "本地隐私优先", "持续迭代")) {
        tags.addView(label(text, 14, Ink.action, true).apply {
            background = shape(Ink.selected, 99)
            pad(16, 6)
        })
    }
    body.put(tags, gap = 12)
    val cards = if (wide) row() else column()
    cards.clipChildren = false
    SponsorChannel.entries.forEachIndexed { i, channel ->
        val gap = if (i == 0) 0 else if (compact) 16 else 24
        val card = sponsorCard(channel)
        if (wide) cards.flex(card, gap) else cards.put(card, gap = gap)
    }
    body.put(cards, gap = if (roomy) 40 else 20)
    val footer = if (wide && screenWidth > 740) row() else column()
    val repo = label("GitHub · harlan-zhang/icar-ai-voice", 16, Ink.muted, true)
    if (footer.orientation == android.widget.LinearLayout.HORIZONTAL) footer.flex(repo) else footer.put(repo)
    footer.put(note("感谢每一位 iCAR 车友的陪伴").apply { leading(R.drawable.ic_sponsor, Ink.action, 19) })
    body.put(footer, gap = if (roomy) 40 else 20)
    return scroll(body)
}

private fun MainActivity.sponsorCard(channel: SponsorChannel): View {
    val wechat = channel == SponsorChannel.WECHAT
    val card = column().raised().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        background = shape(if (wechat) Ink.mint else Ink.sky, 28)
        pad(12, if (roomy) 31 else 20)
    }
    val header = row().apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(36)
        put(icon(channel.icon, if (wechat) Ink.ready else Ink.blue), 30, 30)
        put(label(channel.title, 20, bold = true), gap = 10)
        if (wechat) put(label("推荐", 13, Ink.success, true).apply {
            background = shape(Ink.card, 99)
            pad(10, 4)
        }, gap = 10)
    }
    card.put(header)
    val available = if (wide) (screenWidth - (if (compact) 92 else 124) - 2 * inset - 24) / 2
        else screenWidth - 2 * inset
    val size = (available - 24).coerceIn(128, 286)
    val tray = ImageView(this).apply {
        setImageResource(channel.qr)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "放大${channel.title}二维码"
    }.tappable(Ink.white, 24) { sponsor(channel.title, channel.qr) }.pad(size * 24 / 286)
    card.put(tray, size, size, 18)
    card.put(label("${channel.app}扫一扫 · 金额随意", 16, Ink.muted).apply {
        gravity = Gravity.CENTER
    }, gap = 18)
    return card
}
