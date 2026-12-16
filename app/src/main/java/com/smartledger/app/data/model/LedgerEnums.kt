package com.smartledger.app.data.model

enum class TransactionSource(val displayName: String) {
    WECHAT_NOTIFICATION("微信通知"),
    ALIPAY_NOTIFICATION("支付宝通知"),
    TNG_NOTIFICATION("TNG eWallet通知"),
    MAE_NOTIFICATION("MAE (Maybank)通知"),
    BOC_NOTIFICATION("中国银行通知"),
    CREDIT_CARD_SMS("信用卡短信"),
    WECHAT_BILL_IMPORT("微信账单导入"),
    ALIPAY_BILL_IMPORT("支付宝账单导入"),
    MANUAL("手动记账")
}

enum class TransactionType(val displayName: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    TRANSFER("不计收支/转账")
}

enum class ExpenseCategory(val displayName: String, val colorHex: Long) {
    DINING("餐饮美食", 0xFFFF7043),
    TRANSPORT("交通出行", 0xFF42A5F5),
    SHOPPING("购物消费", 0xFFEC407A),
    GROCERIES("日用百货", 0xFF66BB6A),
    HOUSING("居家缴费", 0xFF26A69A),
    HEALTH("医疗健康", 0xFFEF5350),
    ENTERTAINMENT("休闲娱乐", 0xFFAB47BC),
    EDUCATION("学习办公", 0xFF5C6BC0),
    SOCIAL("人情往来", 0xFFFFCA28),
    OTHER("其他支出", 0xFF78909C)
}

enum class ExclusionMatchType(val displayName: String) {
    CONTAINS("包含关键词"),
    EXACT("完全匹配"),
    REGEX("正则表达式")
}

enum class ExclusionAction(val displayName: String) {
    /** 仍保留流水记录，但标记为不计入统计与预算 */
    MARK_EXCLUDED("保留记录但不计入统计"),

    /** 采集或导入时直接忽略，不写入账本 */
    DROP_ON_CAPTURE("直接忽略不入账")
}
