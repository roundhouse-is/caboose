---
type: Log Entry
title: "Your shopping, phase 1 on iPhone"
description: "Built slices 1 to 6 of Your shopping on iPhone against the frozen phase 1 spec and shared JSON vectors, with UI tests, 40 acceptance screenshots and usage docs."
tags: [log, ios, shopping, orders, watches]
kind: Feature
status: stable
---

Built the iPhone side of phase 1 of [Your shopping](../../usage/shopping.md) as frozen in [Shopping, phase 1 build](../../design/shopping.md#phase-1-build). Added `ShopPage`, `ShopWatch` and `ShopDeal` to the end of `Store.schema` without modifying `Folder`, keeping new code under `ios/Caboose/Shop/`.

Delivered slices 1 through 6 in order: the **Your shopping** folder and locked-backup support; order pages with `OrderRead`, `OrderStep`, `OrderWords`, `TrackLink`, `OrderFit` and mail import; `ShopLook` routing and the chat **Keep this order in Your shopping?** offer; `ReturnDay` and `parcel_today`, `return_day` and `deal` rows in Your turn (with `parcel_today` excluded from the count and `return_day` gathered into `MorningBell`); RFC 9309 `Robots`, `PriceRead`, `ShopCheck` (`Web.appAgent`, per-host daily robots cache, `If-None-Match` / `304`, `BGAppRefreshTask` `is.roundhouse.caboose.shop`) and `AddWatchSheet`; and `Verdict`, `DealNotice`, `ShopBell` (one notice a day, quiet hours 22:00 to 07:00, locked-phone placeholder) and `DealCardSheet` reusing `ChartView`.

All ten sections of `shopping.json` and the three shop sections of `actions.json` pass unchanged, plus URLProtocol stub tests, mutation checks on slices 2 to 6, and `ShopUITests` with 40 acceptance screenshots across light, dark, normal and largest Dynamic Type text sizes.
