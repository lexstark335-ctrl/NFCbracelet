# NFCbracelet

打开手链网址，在顶部的合照上左右滑动，或点「上一张」「下一张」翻看相册。照片下方显示在一起的天数。「查看日期」展开起始日、北京时间的今天和周年倒计时。「玩 Sunset 赛车」在当前标签页打开游戏。

## 心动按钮

安卓 App 首页展示同一套相册和北京时间计数。点「心动 💓」会给已配对的手机发送一次振动通知，页面会显示发送结果和回执。从 1.4 起，每次开始发送时会随机播放「心跳涟漪」「双心相遇」或「粉色情书」中的一款，显示「想你」。首次使用时点「配对与接收」。网页若先打开浏览器，点「用 App 发心动」可进入 App 相册，再点「心动 💓」发送。1.5 新增直达相册的入口。仍在用 1.4，或浏览器未跳转时，可打开[启动帮助](https://lexstark335-ctrl.github.io/NFCbracelet/open-app/)，选择与已装版本对应的入口。

## 两部安卓手机互发心动

双方安装「两个人的心动」，互换配对码并开启接收，即可从一部手机点「心动 💓」，给另一部手机发一次振动通知。支持 Android 8.0 及以上。锁屏接收依赖网络和手机的通知设置。

[下载安卓安装包](https://lexstark335-ctrl.github.io/NFCbracelet/downloads/HeartPair.apk) · [配对和接收说明](./mobile/heartpair/README.md)

## 本地预览

可以直接在浏览器打开 `index.html`，也可以在 `NFCbracelet` 文件夹内用 Python 启动本地预览。

```sh
python -m http.server 8000 --bind 127.0.0.1
```

打开 [本地预览](http://127.0.0.1:8000/) 即可查看。如果从仓库的上一级目录运行同一命令，打开 [项目子路径](http://127.0.0.1:8000/NFCbracelet/)。

## 更新合照或日期

- `assets/` 下的 `couple.jpg`、`autumn-lake.jpg`、`canal.jpg`、`lamppost.jpg`、`hands.jpg` 依次对应城堡、秋日湖畔、河边古装、夜晚路灯和牵手照。横图和竖图都按原比例完整显示。
- 替换照片时，覆盖对应文件，并更新 `index.html` 中该照片的 `alt` 描述与宽高。要追加照片，可复制一个 `.photo-slide` 到 `#photo-track` 末尾，填入新文件的相对路径。显示顺序跟随 HTML，页码自动计算。
- 在 `app.js` 的 `START_DATE` 修改年、月、日。起始日是第 1 天，页面按北京时间零点更新。
- App 编译时会从这里复制网页和照片，离线也能看。更新网页内容后，重新编译并发布 APK 即可更新离线相册。

## 发布并写入手链

仓库用 `main` 保存源码。分支发布时，在 GitHub 仓库的 **Settings → Pages** 中选择 **Deploy from a branch**、`gh-pages` 和 `/(root)`。以后修改照片或页面时，将 `main` 的更新同步到 `gh-pages` 即可重新部署。

部署成功后，从 **Settings → Pages → Visit site** 打开站点，复制实际可从手机访问的 HTTPS 地址。在 NFC Tools 中选择 **Write → Add a record → URL / URI**，填入这一条网址并写到贴纸。用手机碰手链，打开提示，实测照片、日期和赛车入口。

已写入 `https://lexstark335-ctrl.github.io/NFCbracelet/` 的标签可以原样使用。安装 1.1 后，开启系统的「打开支持的链接」，碰手链即可进入相册；如系统先弹出打开提示，点提示进入。未安装 App 的手机可用浏览器查看同一相册。网页与 App 中的今天、纪念天数和周年倒计时均按北京时间零点更新。

账号站点根目录发布了签名关联文件。维护和排查时，可从这两个入口核对。[线上 assetlinks.json](https://lexstark335-ctrl.github.io/.well-known/assetlinks.json) · [安卓验证步骤](./mobile/heartpair/README.md#让原网址打开-app)
