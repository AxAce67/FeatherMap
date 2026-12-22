# ほかのプラグインから地図に出す

店、ワープ、町などを、点の目印と範囲で地図に出せる。`plugin.yml` に `softdepend: [FeatherMap]` を書き、
FeatherMap の jar をコンパイル時だけ参照する（`compileOnly`）。

```java
FeatherMapApi map = Bukkit.getServicesManager().load(FeatherMapApi.class); // FeatherMap がなければ null
if (map != null) {
    MarkerGroup shops = map.group(this, "shops", "お店");
    shops.put("shop-1", Marker.at(location, "パン屋").icon(Icon.SHOP).color(0x2e7d32).text("10 時から 18 時まで"));
    shops.put("street", Area.box("world", 0, 0, 40, 60, 60, 90, "商店街").color(0x8e63ce));
    shops.remove("shop-1");
}
```

- グループごとに、「レイヤー」で出す・出さないを切り替えられる。名前は検索にも出る。
- 同じ id でもう一度 `put` すると置き換わる。どのスレッドから呼んでもいい。
- 保存はしない。プラグインが有効になるたびに足す。無効になると、地図から自動で消える。
- FeatherMap の設定を読み直しても残る。
- 名前と説明は、ただの文字として出る（HTML は使えない）。説明は改行できる。
- アイコン: `PIN`（既定）、`SHOP`、`HOME`、`WARP`、`FLAG`、`STAR`、`INFO`、`WARNING`、`CASTLE`、`TRAIN`、`BOAT`、`MINE`、`FARM`、`EVENT`。
- 非表示のワールドに置いたものは、送らない。
