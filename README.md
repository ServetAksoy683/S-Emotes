# S-Emotes (Paper 1.21.4, ViaVersion uyumlu)

Çark + emote envanteri + klasörden otomatik emote yükleme + kasa (crate) entegrasyonu.

## Derleme
`mvn package` (Java 21) -> `target/EmoteWheel-1.0.0.jar` -> `plugins/` içine at.
Ayrıca: sunucu 1.21.4, ViaVersion opsiyonel (soft-depend).

## Kullanım
- **F tuşu** (trigger.mode) çarkı açar. Çarkta bir emote'a bak -> sol tık / F ile seç, Shift = iptal.
- `/emote` : Emotelarım envanteri. Alttan emote seç -> üstteki slota tıkla = kuşan.
  Slota tıkla (seçim yokken) = çıkar, emote alta geri döner. Sağ tık = önizle. Shift+tık = ilk boş slota tak.
- Slot sayısı: `wheel.default-slots`, izin: `emotewheel.slots.<sayı>` (max 12).

## Arayüz (1.4.0)
Furnace/crafting table gibi gerçek bir ekran: özel çizilmiş çark ekranı ve düzenleme ekranı, vanilla mouse imleciyle.
- **F** (veya `/emote wheel`): çark ekranı. Bir emote'a tıkla = oynar. Ortadaki buton = Emotelarım (düzenleme).
- **Emotelarım:** sağdaki listeden emote'a tıkla (seçilir), soldaki çarktaki bir slota tıkla (takılır).
  Takılı slota tıkla = çıkar. Sağ tık = önizle. Shift+tık = ilk boş slota tak.
Ekranların arka planı resource pack ile çizilir; pack yüklü değilse aynı ekranlar sade (çizimsiz) açılır.
Vurgu rengi: `ui.accent`.

## Emotecraft dosyaları (1.5.0)
`.emotecraft` (ve eski Emotecraft `.json`) dosyalarını emotes klasörüne at: ad, yazar, açıklama ve ikon dosyanın içinden okunur.
Animasyon (kafa, gövde, kollar, bacaklar, dirsek/diz bükülmesi) mod gerektirmeden oynar: oyuncu gizlenir, yerine
display entity'lerden oluşan bir iskelet oynar (kafa oyuncunun skininden, uzuvlar skin renklerinden). Yan dosya
(`ad.yml`) ile free / sound / duration gibi ayarlar verilebilir. Ayarlar: `rig.*`.

## Emote eklemek
Klasöre (`plugins/S-Emotes/emotes/`) png / jpg / gif at, bitti: dosya adı emote adı olur.
Herkese açık olsun istersen `emotes.free-by-default: true`. Hareketli emote için yml (aşağıda).

## Hareket emoteleri (1.2.0)
Karakterin kendi vücut hareketi: `pose` (sitting, sleeping, swimming, fall_flying, spin_attack, sneaking)
ve `timeline` (swing, yaw, pitch, jump, sound, particle; `every`/`times` ile tekrar). Örnekler: `motion-starter.yml`.
Oturma/uzanma Shift'le veya yürüyünce biter (`playback.cancel-on-move`). Oturma yüksekliği: `playback.sit-offset`.
Emotecraft/Blockbench dans animasyonları mod olmadan oynatılamaz.

## Kendi emotelarını ekleme (`plugins/EmoteWheel/emotes/`)
- png / jpg / bmp / **gif (animasyonlu)** -> doğrudan emote olur (dosya adı = id)
- `kalp.png` + `kalp.yml` -> ayarlı emote; `.yml`/`.json` ile tek dosyada çoklu tanım (`starter.yml`)
- `.zip` paket (resim + yml)
- Klasör değişince otomatik yenilenir; `/emote reload` da var.
- Alanlar: name, description, image, free, permission, sound, volume, pitch, particle,
  particle-count, duration, actions (swing | jump | spin), text, icon

## Kasa entegrasyonu
Kilitli (`free: false`) emote'u şu yollarla verebilirsin:
1. **Komut ödülü:** `emote give %player% <id>` (konsol komutu olarak)
2. **Emote kartı eşyası:** `/emote item <oyuncu> <id> [adet]` -> eşyayı kasaya ödül olarak koy.
   Oyuncu sağ tıklayınca emotelarına eklenir (zaten sahipse harcanmaz).
3. İzin: `emotewheel.emote.<id>`
Yeni emote boş slota otomatik takılır (`unlock.auto-equip`).

## Emote resimleri (1.1.0) - resource pack
Resimler artık harita değil, plugin'in otomatik ürettiği resource pack ile gösterilir.
1. Sunucu açılınca `plugins/S-Emotes/pack/S-Emotes-pack.zip` oluşur (emote değişince güncellenir).
2. Zip'i direkt indirme linki veren bir yere yükle (GitHub Release vb.) ve `config.yml` -> `pack.url` yaz.
   Ya da `pack.self-host` ile plugin kendisi sunar (ekstra açık port gerekir).
3. `/emote reload` -> oyuncular girişte paketi indirir.

## B tuşu hakkında
Vanilla client tuş basışını sunucuya göndermez; B için client modu gerekir. Mod
`emotewheel:open` plugin kanalına herhangi bir paket atarsa çark açılır (altyapı hazır).

## Notlar
- Önizleme resimleri map'lere çevrilir (128x128) ve `maps.yml` ile kalıcı tutulur.
- 1.19.4 öncesi client (ViaBackwards) ve Bedrock oyuncular otomatik chest-GUI çarkı alır.
- Balon boyutu/yüksekliği `playback.*` ayarlarından ince ayarlanır (görünmezse `display-transform: FIXED`).
