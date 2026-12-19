---
name: douyin
display: 抖音
packages: ["com.ss.android.ugc.aweme"]
aliases: ["抖音", "抖音商城", "抖音电商", "douyin", "douyinshop"]
sites: ["douyin.com"]
open: 抖音
pace: careful
description: 短视频、直播和商城 App
---
## 是什么
抖音,包名 `com.ss.android.ugc.aweme`。网站是 douyin.com。短视频、商城、直播都在同一个 App 里。

## 快速流程
- **搜索**:优先用 `flow_task(flow=search, app=douyin, query=关键词)`,一次完成打开搜索、输入、提交和读取结果。结果不够时再按普通手机工具继续。

## 功能
- **电商入口**:商城和直播间里的商品入口都在主应用内。早期的电商网页会跳到应用商店。
- **直播间商品**(网页直播间):能读到当前讲解的商品 ID、序号、商品链接、画面上的价格标签,以及接口返回的信息。
- **直播间福袋**(网页直播间):需要登录。条件、口令、倒计时、是否已参与来自接口;有的福袋要花钻石参与。
