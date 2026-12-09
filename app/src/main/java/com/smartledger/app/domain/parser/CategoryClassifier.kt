package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.ExpenseCategory

object CategoryClassifier {
    private val rules: List<Pair<ExpenseCategory, List<String>>> = listOf(
        ExpenseCategory.DINING to listOf(
            "美团", "饿了么", "肯德基", "麦当劳", "星巴克", "瑞幸", "霸王茶姬", "喜茶", "奈雪",
            "蜜雪冰城", "库迪", "奶茶", "咖啡", "餐饮", "饭店", "餐厅", "烧烤", "火锅", "面馆",
            "小吃", "食堂", "外卖", "烤肉", "蛋糕", "面包", "茶饮", "必胜客", "海底捞", "汉堡"
        ),
        ExpenseCategory.TRANSPORT to listOf(
            "滴滴", "高德打车", "花小猪", "曹操出行", "T3出行", "地铁", "公交", "12306", "铁路",
            "航空", "机票", "携程", "去哪儿", "飞猪", "加油", "中石化", "中石油", "充电桩",
            "特来电", "星星充电", "停车", "ETC", "高速", "哈啰", "青桔", "共享单车"
        ),
        ExpenseCategory.SHOPPING to listOf(
            "淘宝", "天猫", "京东", "拼多多", "抖音电商", "得物", "唯品会", "亚马逊", "优衣库",
            "ZARA", "小米", "华为", "Apple", "苹果", "服饰", "鞋", "数码", "商城", "旗舰店"
        ),
        ExpenseCategory.GROCERIES to listOf(
            "盒马", "叮咚买菜", "山姆", "沃尔玛", "永辉", "大润发", "华润万家", "全家", "罗森",
            "7-ELEVEN", "711", "便利店", "超市", "菜市场", "生鲜", "果蔬", "百果园", "屈臣氏",
            "名创优品"
        ),
        ExpenseCategory.HOUSING to listOf(
            "国家电网", "电费", "水费", "燃气", "物业", "房租", "中国移动", "中国联通", "中国电信",
            "话费", "宽带", "供暖", "家政", "自如", "链家"
        ),
        ExpenseCategory.HEALTH to listOf(
            "医院", "诊所", "药房", "药店", "大药房", "体检", "牙科", "口腔", "医保", "挂号",
            "丁香", "阿里健康", "京东健康"
        ),
        ExpenseCategory.ENTERTAINMENT to listOf(
            "电影", "猫眼", "淘票票", "万达影城", "网易云音乐", "QQ音乐", "哔哩哔哩", "B站",
            "爱奇艺", "腾讯视频", "优酷", "Steam", "游戏", "网吧", "KTV", "剧本杀", "健身",
            "游泳", "乐园", "门票"
        ),
        ExpenseCategory.EDUCATION to listOf(
            "书店", "当当", "得到", "知乎", "极客时间", "课程", "培训", "考试", "打印", "文具",
            "OpenAI", "ChatGPT", "Claude", "GitHub", "云服务", "腾讯云", "阿里云", "域名"
        ),
        ExpenseCategory.SOCIAL to listOf(
            "红包", "转账", "亲属卡", "礼金", "送礼", "鲜花", "聚餐"
        )
    )

    fun classify(counterparty: String, note: String = ""): ExpenseCategory {
        val text = "$counterparty $note"
        for ((category, keywords) in rules) {
            if (keywords.any { text.contains(it, ignoreCase = true) }) {
                return category
            }
        }
        return ExpenseCategory.OTHER
    }
}
