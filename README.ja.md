<div align="center">

<img src=".github/icon.png" width="96" height="96" alt="">

# FeatherMap

ワールドを軽い 3D マップにして、ブラウザに表示する（Minecraft プラグイン、Paper / Purpur）

[![build](https://img.shields.io/github/actions/workflow/status/AxAce67/FeatherMap/ci.yml?branch=main&label=build)](https://github.com/AxAce67/FeatherMap/actions/workflows/ci.yml) [![release](https://img.shields.io/github/v/release/AxAce67/FeatherMap?include_prereleases&label=release)](https://github.com/AxAce67/FeatherMap/releases) [![license](https://img.shields.io/github/license/AxAce67/FeatherMap)](LICENSE)<br>
![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1%2B-62B47A) ![server](https://img.shields.io/badge/server-Paper%20%7C%20Purpur-1E88E5) ![Java](https://img.shields.io/badge/Java-21%2B-E76F00)

[English](README.md) | **日本語**

</div>

ダウンロード: [CraftShelf](https://shelf.aki.sh/p/feathermap) · [GitHub Releases](https://github.com/AxAce67/FeatherMap/releases)

ゲームで `/map` と打ち、届いたリンクを開くと、今いる場所を中心にワールドを 3D で見渡せます。スマホでも見られ、Mod は不要です。

<img src=".github/images/ja/day.jpg" width="100%" alt="昼の村と目印">

## できること

- 右ドラッグで地図を回したり傾けたり、ホイールで拡大したりできます。スマホでは 2 本の指で操作できます。「2D」を押すと真上から見られます
- 階段、柵、チェスト、看板、水の流れなども、ゲームと同じ絵と形で見えます。絵は Mojang からダウンロードするので、同意したときだけ使います。同意しなければ単色で表示します
- サーバーの時刻に合わせて昼と夜が変わり、夜はたいまつやランプの周りが光ります
- ネザーは屋根を外した姿で、エンドは島の横や下からも見られます
- プレイヤーのいる場所に顔のアイコンを出し、選ぶと地図が追いかけます。自分の場所は `/map hide` で隠せます
- お店や駅などの目印を置けます。ワールドの境界、ChunkyBorder、WorldGuard の保護範囲、GriefPrevention の土地も出ます
- プレイヤー、目印、範囲、座標を検索できます。場所から場所まで何ブロックあるかも測れます
- いくつものサーバーの地図を、1 つのページで切り替えて見られます

サーバーは外から見えるブロックの情報を送り、ブラウザが地形を組み立てます。洞窟は地図に出ません。

## 画面

| 遠くまで見渡したところ | 夜はたいまつやランプの周りが光る |
| --- | --- |
| <img src=".github/images/ja/far.jpg" width="100%" alt="遠くまで見渡したところ"> | <img src=".github/images/ja/night.jpg" width="100%" alt="夜はたいまつやランプの周りが光る"> |

| ネザー（屋根を外したところ） | エンド |
| --- | --- |
| <img src=".github/images/ja/nether.jpg" width="100%" alt="ネザー（屋根を外したところ）"> | <img src=".github/images/ja/end.jpg" width="100%" alt="エンド"> |

| 距離を測る | スマホの画面 |
| --- | --- |
| <img src=".github/images/ja/measure.jpg" width="100%" alt="距離を測る"> | <img src=".github/images/ja/phone.jpg" width="240" alt="スマホの画面"> |

## はじめ方

1. jar を `plugins/` に入れてサーバーを起動します。
2. ゲームで `/map` と打ってリンクを押すか、ブラウザで `http://<サーバーのアドレス>:8190/` を開きます。
3. 本物のブロックの絵を使うには、`plugins/FeatherMap/config.yml` で `textures.accept-download: true` にして、`/feathermap reload` と打ちます。Minecraft のファイル（約 30 MB、1 回だけ）を Mojang からダウンロードすることに同意したことになります。

すでにある土地の地図は、裏で少しずつ作り、誰かが見ている場所を優先します。そのあとの変化も、ページを開いたまま自動で反映されます。

**ポート 8190 につながる人は、誰でも地図を見られます。** 見せてよいときだけ開けてください。見せたくないワールドは、設定で非表示にできます。

### 集合場所を地図に載せる

駅前で `/map marker add Station` と打ち、`/map marker look Station` でアイコンと色を選びます。どちらも `feathermap.marker` が必要です。

地図で建物の陰になった道を追うには、右ドラッグで視点を回すか、2D に切り替えて真上から見てください。集合が終わったら `/map marker remove Station` で目印を消せます。

![村を中心に地図を回し、丘の向こう側を見る](docs/images/rotate-ja.gif)

### 村までの道のりを測る

`Village` という目印を検索し、地図上の出発点をクリックして「距離を測る」を選びます。曲がり角、目的地の順にクリックすると、最初の区間は 36 ブロック、道のりは合計 84 ブロックと分かります。

自分の地図で試すなら、村に立って `/map marker add Village` で目印を作ります。直線距離だけ知りたいときは、途中の点を打たずに目的地を選びます。

<details>
<summary>実演を見る　村までの道のりを測る</summary>

![Village を検索し、曲がり角を加えて36ブロックから84ブロックに延びる経路](docs/images/route-ja.gif)

</details>

## コマンドと権限

| コマンド | 権限 | 内容 |
|---|---|---|
| `/map` | `feathermap.map` | 今いる場所の地図へのリンク |
| `/map hide`、`show` | `feathermap.hide` | 自分の場所を隠す、また出す。名前は一覧に残る |
| `/map marker add <名前>` | `feathermap.marker` | 立っている場所に目印を置く |
| `/map marker remove <名前>`、`list` | `feathermap.marker` | 目印を消す、一覧を見る |
| `/map marker look <名前>` | `feathermap.marker` | 目印のアイコンと色を、チャットで押して選ぶ |
| `/map marker icon <アイコン> <名前>`、`color <色> <名前>` | `feathermap.marker` | 同じことを打って変える。色は `#2e7d32` のようにも書ける |
| `/feathermap status` | `feathermap.admin` | 状態、地図のファイル、つながっているサーバー |
| `/feathermap reload` | `feathermap.admin` | 設定を再読み込みする |
| `/feathermap render [ワールド]` | `feathermap.admin` | 地図を少しずつ作り直す |
| `/feathermap pause`、`resume` | `feathermap.admin` | 先に作るのを止める、再開する |

最初の 2 つの権限は全員にあります。それ以外は、初期設定では OP だけです。

## 設定

`plugins/FeatherMap/config.yml` にあり、すべての項目に説明が付いています。よく変えるものは次のとおりです。

| 項目 | 初期設定 | 内容 |
|---|---|---|
| `web.port` | `8190` | ページのポート |
| `web.address` | 空 | プレイヤーが開くアドレス。例: `https://map.example.com` |
| `web.title` | `FeatherMap` | ページの一番上に出る題名 |
| `worlds` | 全部 | ワールドの名前、順番、非表示 |
| `servers` | このサーバー | ページに出す他のサーバー（下） |
| `folders` | プラグインの中 | 地図のファイルの置き場所 |
| `textures.accept-download` | `false` | 本物のブロックの絵を Mojang から取る |
| `render-threads` | `1` | 地図を作るスレッドの数 |
| `premake` | `true` | すでにある土地の地図を先に作る |
| `refresh-minutes` | `360` | これより古い場所を、見られたときに作り直す（WorldEdit などの変化を拾うため） |
| `show-players` | `true` | プレイヤーを地図に出す |

## 複数のサーバー

すべてのサーバーに FeatherMap を入れ、プレイヤーが開くページのサーバーを 1 つ決めます。その `config.yml` に、他のサーバーを書きます。

```yaml
servers:
  this:
    name: 生活サーバー
  creative:
    address: http://10.0.0.2:8190
    name: クリエイティブ
```

決めたサーバーが他の地図を中継します。他のサーバーは、そこからつながればよく、外に公開する必要はありません。
観戦中、透明、姿を消しているプレイヤーは、どのサーバーでも出ません。

他のサーバーの `/map` でもこのページを開くには、それぞれの `config.yml` に次のように書きます。

```yaml
web:
  address: https://map.example.com
  server-id: creative
```

## BlueMap との比較

同じワールド（2048×2048 ブロックとその周り、23,716 チャンク）の地図を全部作ったときの値です。どちらも 1 スレッドで、Apple M5 の Mac と
Paper 1.21.8 を使いました。2026 年 12 月 22 日に、FeatherMap の作者が 1 回ずつ測りました。

| | FeatherMap 0.1.0 | BlueMap 5.16 |
|---|---|---|
| 時間 | 約 3 分 40 秒 | 約 17 分 |
| CPU 時間 | 約 310 秒 | 約 1,620 秒 |
| 地図のファイル | 11.6 MB | 345 MB |

同じ仕事をしているわけではありません。BlueMap は洞窟も持っているので、地図の中で洞窟を歩けます。結果はワールドやパソコンによって変わります。

## 他のプラグインから使う

店、ワープ、町などを地図に出せます。`plugin.yml` に `softdepend: [FeatherMap]` を書きます。

```java
FeatherMapApi map = Bukkit.getServicesManager().load(FeatherMapApi.class); // FeatherMap がなければ null
if (map != null) {
    MarkerGroup shops = map.group(this, "shops", "お店");
    shops.put("shop-1", Marker.at(location, "パン屋").icon(Icon.SHOP).color(0x2e7d32).text("10 時から 18 時まで"));
    shops.put("street", Area.box("world", 0, 0, 40, 60, 60, 90, "商店街").color(0x8e63ce));
}
```

保存はしないので、プラグインが有効になるたびに追加してください。詳しくは [docs/api.md](docs/api.md) にあります。

## 動作環境

- Paper 1.21.1 以降（Purpur などの派生版も可）。Paper 1.21.1、1.21.4、1.21.8、1.21.11、26.1.2、26.2、26.3、26.4.1（アルファ版）で動作を確認しました。
- Java 21 以降（使う Paper のバージョンが必要とするもの）
- ページ用の空いているポート（初期設定は 8190）
- WebGL2 が使えるブラウザ
- ページもメッセージも日本語と英語。見る人の言語で出ます
- サーバーのバージョンや人数などの統計を、匿名で [bStats](https://bstats.org) に送ります。止めるには `plugins/bStats/config.yml` で `enabled: false` にします
- 新しい版があるかを、1 日 2 回 [CraftShelf](https://shelf.aki.sh) に問い合わせます。送るのは、このプラグインと Minecraft のバージョンだけです。止めるには `config.yml` で `update-check: false` にします

## ビルド

```bash
./gradlew build   # コンパイル、単体テスト、paper/build/libs/FeatherMap-<バージョン>.jar
```

| フォルダ | 内容 |
|---|---|
| `core` | どのブロックをどう縮めて送るか。サーバーの API を使わず、単体テスト付き |
| `paper` | プラグイン本体: Web サーバー、チャンクの読み取り、変化の追跡、コマンド |
| `paper/src/main/resources/web` | ページ |
| `docs/設計.md` | 仕組みと、その理由 |

## ライセンス

[MIT](LICENSE)。ページには Material Web、Material Symbols、Lit、tslib が入っていて、それぞれ
[元のライセンス](paper/src/main/resources/web/LICENSES.txt)に従います。

Minecraft の公式製品ではありません。Mojang や Microsoft の承認は受けておらず、関係もありません。ブロックの絵は Mojang のもので、同梱していません。
