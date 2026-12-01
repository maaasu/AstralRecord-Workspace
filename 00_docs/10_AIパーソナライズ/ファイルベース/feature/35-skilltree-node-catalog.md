# Skilltree ノードカタログ

## 役割

この文書は、同じ能力を表すスキルツリーノードの名称・アイコン・タグを統一するためのコンテンツ設計カタログです。AI を含む制作者は、新規ノードを作る前にこの文書と `40_filebase/35.features.skilltree/nodes/*.json` を確認します。

JSON のノード定義は、実際の `effects`、`pointType`、`pointCost`、表示情報の正本です。このカタログは JSON を置き換えず、再利用するノードの判断基準と採用済み表現を示します。

node JSONの契約には`lore`を定義しません。Pluginとエディターでノード固有の説明を表示しません。

## 再利用の判断

`effects[]` の全要素を一組の能力として扱い、次のすべてが一致するときだけ既存の表現を流用します。個別の効果が一つだけ一致しても、ほかの効果が追加・削除・変更されている場合は流用しません。

- 効果種別と対象（例: `status` / `MAX_HEALTH`）
- 補正種別と数値（例: `FLAT` / `10`）
- 使用許可の場合は対象スキル ID

`effects[]` の組合せが変わる場合は別ノードを作ります。プレイヤーへ提示する役割、PP / CP の種別、コスト、職業条件、配置は進行設計上の属性であり、それだけを理由に同じ能力の表示名・アイコン・タグを変えません。似た能力でも、異なる数値または異なる効果の組合せを同じ名前・アイコンで表してプレイヤーを誤認させてはいけません。

## 採用済みの共通表現

| カタログ ID | 効果 | 表示名 | アイコン | タグ |
|---|---|---|---|---|
| `skill-adventurer-meditation` | `skill` / `adventurer_meditation` | `&dメディテーション` | `CAMPFIRE` | `root`, `shared`, `core`, `early` |
| `status-strength-flat-1` | `STRENGTH` / `FLAT` / `1` | `&dパワー` | `BLAZE_POWDER` | `status`, `primary`, `strength`, `ember` |
| `status-dexterity-flat-1` | `DEXTERITY` / `FLAT` / `1` | `&dテクニック` | `ARROW` | `status`, `primary`, `dexterity` |
| `status-intelligence-flat-1` | `INTELLIGENCE` / `FLAT` / `1` | `&dマインド` | `ENCHANTED_BOOK` | `status`, `primary`, `intelligence`, `astral` |
| `status-vitality-flat-1` | `VITALITY` / `FLAT` / `1` | `&dタフネス` | `OAK_SAPLING` | `status`, `primary`, `durability` |
| `status-agility-flat-1` | `AGILITY` / `FLAT` / `1` | `&dアジリティ` | `FEATHER` | `status`, `primary`, `agility`, `wind` |
| `status-luck-flat-1` | `LUCK` / `FLAT` / `1` | `&dラック` | `GOLD_NUGGET` | `status`, `primary`, `luck` |
| `status-energy-regen-flat-1` | `ENERGY_REGEN` / `FLAT` / `1` | `&dエナジーリジェネ` | `BAMBOO` | `status`, `energy` |
| `status-energy-cost-reduction-flat-0-2` | `ENERGY_COST_REDUCTION` / `FLAT` / `0.2` | `&dエナジーセーブ` | `BAMBOO` | `status`, `resource`, `energy` |
| `status-cooldown-reduction-flat-0-2` | `COOLDOWN_REDUCTION` / `FLAT` / `0.2` | `&dクールダウン` | `CLOCK` | `status`, `resource` |
| `status-mana-cost-reduction-flat-0-2` | `MANA_COST_REDUCTION` / `FLAT` / `0.2` | `&dマナセーブ` | `INK_SAC` | `status`, `resource`, `mana` |
| `status-cast-time-reduction-flat-0-2` | `CAST_TIME_REDUCTION` / `FLAT` / `0.2` | `&dクイックキャスト` | `WRITABLE_BOOK` | `status`, `intelligence`, `mana` |
| `status-attack-flat-1` | `ATTACK` / `FLAT` / `1` | `&dアタック` | `IRON_SWORD` | `status`, `offense` |
| `status-defense-flat-1` | `DEFENSE` / `FLAT` / `1` | `&dガード` | `OBSIDIAN` | `status`, `defense`, `durability`, `stone` |
| `status-magic-defense-flat-1` | `MAGIC_DEFENSE` / `FLAT` / `1` | `&d魔法ガード` | `ENCHANTED_GOLDEN_APPLE` | `status`, `defense`, `astral` |
| `status-max-health-flat-10` | `MAX_HEALTH` / `FLAT` / `10` | `&dライフII` | `HEART_OF_THE_SEA` | `status`, `resource`, `health`, `starlight` |
| `status-max-mana-flat-10` | `MAX_MANA` / `FLAT` / `10` | `&dマナII` | `AMETHYST_SHARD` | `status`, `resource`, `mana`, `azure` |
| `status-max-energy-flat-5` | `MAX_ENERGY` / `FLAT` / `5` | `&dエナジーII` | `ENDER_PEARL` | `status`, `resource`, `energy` |
| `status-movement-speed-flat-1` | `MOVEMENT_SPEED` / `FLAT` / `1` | `&dムーブスピード` | `SUGAR` | `status`, `agility`, `wind` |
| `status-mp-regen-flat-1` | `MP_REGEN` / `FLAT` / `1` | `&dマナリジェネ` | `PRISMARINE_CRYSTALS` | `status`, `resource`, `mana`, `azure` |
| `skill-administrator-shield-recharge` | `skill` / `administrator_shield_recharge` | `&bシールドリチャージ` | `SHIELD` | `defense` |
| `skill-swordsman-shield-drain` | `skill` / `swordsman_shield_drain` | `&bシールドドレイン` | `TUBE_CORAL` | `offense` |
| `skill-swordsman-flame-rush` | `skill` / `swordsman_flame_rush` | `&6フレイムラッシュ` | `CRIMSON_ROOTS` | `fire` |
| `skill-swordsman-bastion-strike` | `skill` / `swordsman_bastion_strike` | `&bバスティオンストライク` | `SOUL_CAMPFIRE` | `defense` |
| `skill-swordsman-exept-stamp` | `skill` / `swordsman_exept_stamp` | `&6エクゼプトスタンプ` | `ANVIL` | `offense`, `status` |
| `skill-hunter-crash-arrow` | `skill` / `hunter_crash_arrow` | `&bクラッシュアロー` | `TARGET` | `offense` |
| `skill-hunter-heal-arrow` | `skill` / `hunter_heal_arrow` | `&aヒールアロー` | `GLOW_BERRIES` | `light` |
| `skill-sharpshooter-heal-arrow-alpha` | `skill` / `archer_heal_arrow_alpha` | `&aヒールアローα` | `GLOW_BERRIES` | `light` |
| `skill-sharpshooter-spreading-ambition` | `skill` / `sharpshooter_spreading_ambition` | `&a拡散する野望` | `TORCHFLOWER_SEEDS` | `offense` |
| `skill-sharpshooter-phantom-shot` | `skill` / `sharpshooter_phantom_shot` | `&5ファントムショット` | `GLOW_INK_SAC` | `offense`, `dark`, `astral` |
| `skill-phantom-archer-heal-arrow-alpha` | `skill` / `archer_heal_arrow_alpha` | `&aヒールアローα` | `GLOW_BERRIES` | `light` |
| `skill-phantom-archer-phantom-shot` | `skill` / `sharpshooter_phantom_shot` | `&5ファントムショット` | `GLOW_INK_SAC` | `offense`, `dark`, `astral` |
| `skill-hunter-spell-step` | `skill` / `hunter_spell_step` | `&eスペルステップ` | `ENDER_PEARL` | `agility`, `wind` |
| `skill-hunter-build-up` | `skill` / `hunter_build_up` | `&eビルドアップ` | `TIPPED_ARROW` | `offense`, `wind` |
| `skill-mage-arcane-flow` | `skill` / `mage_arcane_flow` | `&dアーケインフロー` | `ENCHANTED_BOOK` | `core`, `mana`, `astral` |
| `skill-mage-sparking` | `skill` / `mage_sparking` | `&eスパーキング` | `GLOWSTONE_DUST` | `lightning`, `shocked` |
| `skill-mage-fireball` | `skill` / `mage_fireball` | `&6ファイアーボール` | `FIRE_CHARGE` | `fire`, `ember` |
| `skill-mage-frost-blizzard` | `skill` / `mage_frost_blizzard` | `&bフロストブリザード` | `DIAMOND_NAUTILUS_ARMOR` | `ice`, `azure` |
| `skill-mage-frost-ball` | `skill` / `mage_frost_ball` | `&bフロストボール` | `SNOWBALL` | `ice`, `azure` |
| `skill-administrator-just-dodge` | `skill` / `administrator_just_dodge` | `&eジャスト回避` | `RABBIT_FOOT` | `defense`, `agility`, `wind` |
| `status-normal-attack-damage-increase-flat-0-5` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.5` | `&dノーマルダメージ` | `STONE_SWORD` | `status`, `offense`, `strength` |
| `status-accuracy-flat-0-5` | `ACCURACY` / `FLAT` / `0.5` | `&dエイム` | `SPYGLASS` | `status`, `offense`, `agility` |
| `status-skill-damage-increase-flat-0-5` | `SKILL_DAMAGE_INCREASE` / `FLAT` / `0.5` | `&dスキルダメージ` | `BOOK` | `status`, `offense`, `intelligence`, `astral` |
| `status-accuracy-flat-0-2` | `ACCURACY` / `FLAT` / `0.2` | `&dライトエイム` | `SPYGLASS` | `status`, `offense`, `agility` |
| `status-critical-rate-flat-0-2` | `CRITICAL_RATE` / `FLAT` / `0.2` | `&dライトクリティカル` | `FLINT` | `status`, `offense`, `accuracy` |
| `status-normal-attack-damage-increase-flat-0-2` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.2` | `&dライトノーマルダメージ` | `STONE_SWORD` | `status`, `offense`, `strength` |
| `status-skill-damage-increase-flat-0-2` | `SKILL_DAMAGE_INCREASE` / `FLAT` / `0.2` | `&dライトスキルダメージ` | `BOOK` | `status`, `offense`, `intelligence`, `astral` |
| `status-three-element-resistance-flat-0-5` | `FIRE_RESISTANCE` / `FLAT` / `0.5` + `ICE_RESISTANCE` / `FLAT` / `0.5` + `LIGHTNING_RESISTANCE` / `FLAT` / `0.5` | `&dエレメントガード` | `PRISMARINE_SHARD` | `status`, `defense`, `element` |
| `status-fire-resistance-flat-0-5` | `FIRE_RESISTANCE` / `FLAT` / `0.5` | `&dファイアガード` | `MAGMA_CREAM` | `status`, `defense`, `fire` |
| `status-ice-resistance-flat-0-5` | `ICE_RESISTANCE` / `FLAT` / `0.5` | `&dアイスガード` | `ICE` | `status`, `defense`, `ice` |
| `status-lightning-resistance-flat-0-5` | `LIGHTNING_RESISTANCE` / `FLAT` / `0.5` | `&dサンダーガード` | `LIGHTNING_ROD` | `status`, `defense`, `lightning` |
| `status-adventurer-strength-notable` | `STRENGTH` / `FLAT` / `1` + `MELEE_ATTACK` / `FLAT` / `1` | `&6剛腕` | `IRON_AXE` | `status`, `notable`, `strength`, `offense` |
| `status-adventurer-steadfast-notable` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1.1` | `&6不動の構え` | `SHIELD` | `status`, `notable`, `strength`, `defense`, `durability` |
| `status-adventurer-heavy-strike-notable` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.5` + `SHIELD_BREAK` / `FLAT` / `0.25` | `&6重撃` | `NETHERITE_SWORD` | `status`, `notable`, `strength`, `offense` |
| `status-adventurer-full-force-keystone` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.6` + `SHIELD_BREAK` / `FLAT` / `0.35` + `ATTACK_SPEED` / `FLAT` / `-2` | `&c渾身` | `NETHERITE_AXE` | `status`, `keystone`, `strength`, `offense` |
| `status-adventurer-strength-gateway` | `ATTACK` / `FLAT` / `1` + `MAX_ENERGY` / `FLAT` / `2` | `&b剛剣の道標` | `LODESTONE` | `status`, `gateway`, `strength`, `offense`, `energy` |
| `status-adventurer-hawk-eye-notable` | `DEXTERITY` / `FLAT` / `1` + `ACCURACY` / `FLAT` / `0.5` | `&6鷹の目` | `SPYGLASS` | `status`, `notable`, `dexterity`, `accuracy` |
| `status-adventurer-acrobatics-notable` | `ENERGY_REGEN` / `FLAT` / `1` + `ENERGY_COST_REDUCTION` / `FLAT` / `0.2` | `&6軽業` | `PHANTOM_MEMBRANE` | `status`, `notable`, `agility`, `wind`, `energy` |
| `status-adventurer-rapid-shot-notable` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.3` + `RANGED_DEFENSE_PENETRATION_RATE` / `FLAT` / `0.1` | `&6速射` | `CROSSBOW` | `status`, `notable`, `dexterity`, `wind`, `offense`, `energy` |
| `status-adventurer-focus-keystone` | `ACCURACY` / `FLAT` / `0.5` + `CRITICAL_RATE` / `FLAT` / `0.5` + `MAX_HEALTH` / `FLAT` / `-5` | `&c一点集中` | `SPECTRAL_ARROW` | `status`, `keystone`, `dexterity`, `accuracy`, `offense` |
| `status-adventurer-wind-gateway` | `AGILITY` / `FLAT` / `1` + `MAX_ENERGY` / `FLAT` / `2` | `&b疾風の道標` | `RECOVERY_COMPASS` | `status`, `gateway`, `agility`, `wind`, `energy` |
| `status-adventurer-wisdom-notable` | `INTELLIGENCE` / `FLAT` / `1` + `MAX_MANA` / `FLAT` / `5` | `&6叡智` | `KNOWLEDGE_BOOK` | `status`, `notable`, `intelligence`, `astral`, `mana` |
| `status-adventurer-mana-flow-notable` | `MP_REGEN` / `FLAT` / `1` + `MANA_COST_REDUCTION` / `FLAT` / `0.2` | `&6魔力循環` | `CONDUIT` | `status`, `notable`, `astral`, `mana` |
| `status-adventurer-spell-power-notable` | `CAST_TIME_REDUCTION` / `FLAT` / `0.3` | `&6術式強化` | `WRITABLE_BOOK` | `status`, `notable`, `intelligence`, `astral`, `offense` |
| `status-adventurer-stargazer-cost-keystone` | `SKILL_DAMAGE_INCREASE` / `FLAT` / `0.7` + `MAGIC_DEFENSE_PENETRATION_RATE` / `FLAT` / `0.1` + `MAX_HEALTH` / `FLAT` / `-7` | `&c星詠みの代償` | `DRAGON_BREATH` | `status`, `keystone`, `intelligence`, `astral`, `mana` |
| `status-adventurer-stargazer-gateway` | `MAX_MANA` / `FLAT` / `4` + `MAX_ENERGY` / `FLAT` / `2` | `&b星詠みの道標` | `LECTERN` | `status`, `gateway`, `astral`, `mana`, `energy` |
| `status-adventurer-vigor-notable` | `VITALITY` / `FLAT` / `1` + `MAX_HEALTH` / `FLAT` / `5` + `HP_REGEN` / `FLAT` / `0.5` | `&6頑健` | `GOLDEN_APPLE` | `status`, `notable`, `durability`, `health` |
| `status-adventurer-iron-wall-notable` | `DEFENSE` / `FLAT` / `1` + `MAGIC_DEFENSE` / `FLAT` / `1` | `&6鉄壁` | `NETHERITE_CHESTPLATE` | `status`, `notable`, `durability`, `defense` |
| `status-adventurer-star-blessing-notable` | `FIRE_RESISTANCE` / `FLAT` / `0.5` + `ICE_RESISTANCE` / `FLAT` / `0.5` + `LIGHTNING_RESISTANCE` / `FLAT` / `0.5` + `NONE_RESISTANCE` / `FLAT` / `1` | `&6星の加護` | `TOTEM_OF_UNDYING` | `status`, `notable`, `durability`, `defense`, `element` |
| `status-adventurer-unyielding-keystone` | `DAMAGE_REDUCTION_RATE` / `FLAT` / `0.5` + `MAX_HEALTH` / `FLAT` / `5` + `FINAL_DAMAGE_MULTIPLIER` / `FLAT` / `-1.4` | `&c不屈` | `RESPAWN_ANCHOR` | `status`, `keystone`, `durability`, `defense`, `health` |
| `status-adventurer-great-tree-gateway` | `MAX_HEALTH` / `FLAT` / `3` + `DAMAGE_REDUCTION_RATE` / `FLAT` / `0.2` | `&b大樹の道標` | `BELL` | `status`, `gateway`, `durability`, `health`, `defense` |
| `status-max-health-flat-5` | `MAX_HEALTH` / `FLAT` / `5` | `&dライフ` | `RED_CANDLE` | `status`, `resource`, `health` |
| `status-max-mana-flat-5` | `MAX_MANA` / `FLAT` / `5` | `&dマナ` | `LIGHT_BLUE_DYE` | `status`, `resource`, `mana` |
| `status-max-energy-flat-3` | `MAX_ENERGY` / `FLAT` / `3` | `&dエナジー` | `STRING` | `status`, `resource`, `energy` |
| `status-max-health-flat-3` | `MAX_HEALTH` / `FLAT` / `3` | `&dミニライフ` | `RED_CANDLE` | `status`, `resource`, `health` |
| `status-max-mana-flat-3` | `MAX_MANA` / `FLAT` / `3` | `&dミニマナ` | `LIGHT_BLUE_DYE` | `status`, `resource`, `mana` |
| `status-max-energy-flat-2` | `MAX_ENERGY` / `FLAT` / `2` | `&dミニエナジー` | `STRING` | `status`, `resource`, `energy` |
| `status-critical-damage-flat-1` | `CRITICAL_DAMAGE` / `FLAT` / `1` | `&dクリティカルダメージ` | `FLINT` | `status`, `offense` |
| `status-super-critical-damage-flat-1` | `SUPER_CRITICAL_DAMAGE` / `FLAT` / `1` | `&d超星ダメージ` | `AMETHYST_CLUSTER` | `status`, `offense`, `astral` |
| `status-shield-recharge-reduction-flat-0-5` | `SHIELD_RECHARGE_REDUCTION` / `FLAT` / `0.5` | `&bクイックリチャージII` | `NAUTILUS_SHELL` | `status`, `defense`, `shield` |
| `status-knockback-resistance-flat-1` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1` | `&dノックバックガード` | `IRON_BOOTS` | `status`, `defense`, `durability` |
| `status-melee-defense-flat-1` | `MELEE_DEFENSE` / `FLAT` / `1` | `&d近接ガード` | `IRON_CHESTPLATE` | `status`, `defense` |
| `status-swordsman-honed-blade-notable` | `CRITICAL_RATE` / `FLAT` / `0.5` + `SHIELD_BREAK` / `FLAT` / `0.33` | `&6研ぎ澄ます刃` | `GRINDSTONE` | `status`, `notable`, `strength`, `offense` |
| `status-swordsman-critical-stance-notable` | `CRITICAL_RATE` / `FLAT` / `0.5` + `CRITICAL_DAMAGE` / `FLAT` / `1` | `&6会心の構え` | `DIAMOND_SWORD` | `status`, `notable`, `offense` |
| `status-swordsman-iron-cutter-notable` | `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.6` + `CRITICAL_DAMAGE` / `FLAT` / `1` | `&6斬鉄` | `SHEARS` | `status`, `notable`, `offense` |
| `status-swordsman-readiness-notable` | `ACCURACY` / `FLAT` / `0.5` + `AGILITY` / `FLAT` / `1` | `&6見切り` | `OBSERVER` | `status`, `notable`, `accuracy`, `agility` |
| `status-swordsman-fatal-slash-notable` | `CRITICAL_DAMAGE` / `FLAT` / `1` + `ATTACK` / `FLAT` / `1` | `&6必殺の一閃` | `GOLDEN_SWORD` | `status`, `notable`, `offense` |
| `status-swordsman-swordsman-pride-notable` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1.6` + `MAX_HEALTH` / `FLAT` / `9` | `&6剣士の矜持` | `IRON_HELMET` | `status`, `notable`, `strength`, `health` |
| `status-swordsman-reckless-sword-keystone` | `CRITICAL_RATE` / `FLAT` / `0.5` + `CRITICAL_DAMAGE` / `FLAT` / `2.1` + `DEFENSE` / `FLAT` / `-3` | `&c捨て身の剣` | `WITHER_SKELETON_SKULL` | `status`, `keystone`, `offense` |
| `status-swordsman-fierce-blade-gateway` | `STRENGTH` / `FLAT` / `1` + `CRITICAL_RATE` / `FLAT` / `0.5` | `&b烈刃の道標` | `RED_BANNER` | `status`, `gateway`, `strength`, `offense` |
| `status-swordsman-step-in-notable` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1.6` + `SHIELD_BREAK` / `FLAT` / `0.25` | `&6踏み込み` | `LEATHER_BOOTS` | `status`, `notable`, `agility`, `shield` |
| `status-swordsman-shield-crusher-notable` | `SHIELD_BREAK` / `FLAT` / `0.25` + `NORMAL_ATTACK_DAMAGE_INCREASE` / `FLAT` / `0.5` | `&6盾砕き` | `STONE_AXE` | `status`, `notable`, `shield`, `offense` |
| `status-swordsman-super-critical-flash-notable` | `SUPER_CRITICAL_RATE` / `FLAT` / `0.3` + `SUPER_CRITICAL_DAMAGE` / `FLAT` / `1.2` | `&6超星の閃き` | `FIREWORK_ROCKET` | `status`, `notable`, `astral`, `offense` |
| `status-swordsman-swift-step-notable` | `MAX_ENERGY` / `FLAT` / `3` + `MAX_HEALTH` / `FLAT` / `7` | `&6疾駆` | `GOLDEN_BOOTS` | `status`, `notable`, `agility`, `energy` |
| `status-swordsman-combo-training-notable` | `NORMAL_ATTACK_DEGRADATION_DELAY` / `FLAT` / `1` + `ACCURACY` / `FLAT` / `0.8` | `&6連撃の心得` | `IRON_CHAIN` | `status`, `notable`, `offense`, `accuracy` |
| `status-swordsman-fighting-spirit-notable` | `ENERGY_REGEN` / `FLAT` / `1` + `MAX_ENERGY` / `FLAT` / `3` + `MAX_MANA` / `FLAT` / `7` | `&6闘気` | `BLAZE_ROD` | `status`, `notable`, `resource`, `energy` |
| `status-swordsman-siege-strike-keystone` | `SHIELD_BREAK` / `FLAT` / `0.25` + `SUPER_CRITICAL_DAMAGE` / `FLAT` / `3.1` + `CRITICAL_RATE` / `FLAT` / `-1.9` | `&c破城の一撃` | `TNT` | `status`, `keystone`, `shield`, `astral` |
| `status-swordsman-shield-break-gateway` | `SHIELD_BREAK` / `FLAT` / `0.25` + `AGILITY` / `FLAT` / `1` | `&b破盾の道標` | `YELLOW_BANNER` | `status`, `gateway`, `shield`, `agility` |
| `status-swordsman-shield-training-notable` | `MAX_SHIELD` / `FLAT` / `2` + `DEFENSE` / `FLAT` / `1` + `SHIELD_BREAK` / `FLAT` / `0.36` | `&6盾の心得` | `IRON_DOOR` | `status`, `notable`, `shield`, `defense` |
| `status-swordsman-sturdy-shield-notable` | `MAX_SHIELD` / `FLAT` / `2` + `MAGIC_DEFENSE` / `FLAT` / `1` | `&6堅牢の盾` | `IRON_BLOCK` | `status`, `notable`, `shield`, `defense` |
| `status-swordsman-restored-shield-notable` | `SHIELD_RECHARGE_REDUCTION` / `FLAT` / `0.5` + `MAX_SHIELD` / `FLAT` / `2` | `&6再起の盾` | `ECHO_SHARD` | `status`, `notable`, `shield`, `defense` |
| `status-swordsman-warding-shield-notable` | `MAGIC_DEFENSE` / `FLAT` / `1` + `MAX_MANA` / `FLAT` / `6` + `ACCURACY` / `FLAT` / `0.7` | `&6魔を弾く盾` | `AMETHYST_BLOCK` | `status`, `notable`, `astral`, `mana` |
| `status-swordsman-guardian-oath-notable` | `SUPPORT_POWER` / `FLAT` / `1` + `MAX_SHIELD` / `FLAT` / `2` | `&6守護者の誓い` | `LANTERN` | `status`, `notable`, `shield`, `defense` |
| `status-swordsman-iron-will-notable` | `VITALITY` / `FLAT` / `1` + `MAX_HEALTH` / `FLAT` / `9` + `MAX_SHIELD` / `FLAT` / `2` | `&6鉄の意志` | `CHAINMAIL_CHESTPLATE` | `status`, `notable`, `durability`, `shield` |
| `status-swordsman-unfallen-shield-keystone` | `MAX_SHIELD` / `FLAT` / `4` + `SHIELD_RECHARGE_REDUCTION` / `FLAT` / `1.3` + `MAX_HEALTH` / `FLAT` / `-14` | `&c不落の盾` | `CRYING_OBSIDIAN` | `status`, `keystone`, `shield`, `defense` |
| `status-swordsman-guardian-gateway` | `MAX_SHIELD` / `FLAT` / `2` + `MAX_MANA` / `FLAT` / `5` | `&b守護の道標` | `BLUE_BANNER` | `status`, `gateway`, `shield`, `mana` |
| `status-swordsman-robust-body-notable` | `VITALITY` / `FLAT` / `1` + `MAX_HEALTH` / `FLAT` / `7` | `&6頑強な体` | `COOKED_BEEF` | `status`, `notable`, `durability`, `health` |
| `status-swordsman-iron-armor-notable` | `DEFENSE` / `FLAT` / `1` + `MELEE_DEFENSE` / `FLAT` / `1` | `&6鉄甲` | `DIAMOND_CHESTPLATE` | `status`, `notable`, `defense`, `durability` |
| `status-swordsman-immovable-stance-notable` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1.4` + `DAMAGE_REDUCTION_RATE` / `FLAT` / `0.4` + `ACCURACY` / `FLAT` / `0.8` | `&6仁王立ち` | `SMITHING_TABLE` | `status`, `notable`, `defense`, `durability` |
| `status-swordsman-three-realms-notable` | `FIRE_RESISTANCE` / `FLAT` / `0.8` + `ICE_RESISTANCE` / `FLAT` / `0.8` + `LIGHTNING_RESISTANCE` / `FLAT` / `0.8` + `NONE_RESISTANCE` / `FLAT` / `2.8` | `&6三界の守り` | `MAGMA_CREAM` | `status`, `notable`, `defense`, `element` |
| `status-swordsman-frontline-shield-notable` | `MAX_HEALTH` / `FLAT` / `5` + `DEFENSE` / `FLAT` / `1` | `&6前線の盾` | `STONE_BRICKS` | `status`, `notable`, `health`, `defense` |
| `status-swordsman-steel-body-notable` | `VITALITY` / `FLAT` / `1` + `MAX_HEALTH` / `FLAT` / `5` + `HP_REGEN` / `FLAT` / `0.8` + `MAX_MANA` / `FLAT` / `7` | `&6鋼の肉体` | `DEEPSLATE` | `status`, `notable`, `durability`, `health` |
| `status-swordsman-fortification-keystone` | `DAMAGE_REDUCTION_RATE` / `FLAT` / `1.5` + `MELEE_DEFENSE` / `FLAT` / `1` + `AGILITY` / `FLAT` / `-1` | `&c城塞化` | `REINFORCED_DEEPSLATE` | `status`, `keystone`, `defense`, `durability` |
| `status-swordsman-rampart-gateway` | `KNOCKBACK_RESISTANCE` / `FLAT` / `1.4` | `&b城壁の道標` | `GREEN_BANNER` | `status`, `gateway`, `durability`, `element` |

表の表示名には JSON に保存する Legacy color code を含めます。同じ能力を追加するときは、表の表示名、`icon`、タグをすべて同一にします。`administrator_just_dodge` は冒険者 `1350` とハンター `1355` で同じ表現を再利用します。各配置済みノードには、従来どおり一意の `nodeId` を割り当てます。

## PPノードの選択効果・強ノード

### 選択ノード

各1PPです。候補は左から定義順で、選んだ基本能力値だけに `FLAT +1` を適用します。解放後のアイコンは選んだ候補の素材を使用します。

| 方向・種類 | 表示名 | 未解放アイコン | 候補と解放後アイコン | タグ |
|---|---|---|---|---|
| 北 X | `&dパワー／タフネス` | `RED_DYE` | `STRENGTH`（`BLAZE_POWDER`） / `VITALITY`（`OAK_SAPLING`） | `status`, `primary`, `strength`, `durability` |
| 北 Y | `&dパワー／アジリティ` | `ORANGE_DYE` | `STRENGTH`（`BLAZE_POWDER`） / `AGILITY`（`FEATHER`） | `status`, `primary`, `strength`, `agility` |
| 東 X | `&dテクニック／アジリティ` | `LIME_DYE` | `DEXTERITY`（`ARROW`） / `AGILITY`（`FEATHER`） | `status`, `primary`, `dexterity`, `agility` |
| 東 Y | `&dテクニック／パワー` | `GREEN_DYE` | `DEXTERITY`（`ARROW`） / `STRENGTH`（`BLAZE_POWDER`） | `status`, `primary`, `dexterity`, `strength` |
| 南 X | `&dタフネス／マインド` | `BROWN_DYE` | `VITALITY`（`OAK_SAPLING`） / `INTELLIGENCE`（`ENCHANTED_BOOK`） | `status`, `primary`, `durability`, `intelligence` |
| 南 Y | `&dタフネス／ラック` | `YELLOW_DYE` | `VITALITY`（`OAK_SAPLING`） / `LUCK`（`GOLD_NUGGET`） | `status`, `primary`, `durability`, `luck` |
| 西 X | `&dマインド／テクニック` | `CYAN_DYE` | `INTELLIGENCE`（`ENCHANTED_BOOK`） / `DEXTERITY`（`ARROW`） | `status`, `primary`, `intelligence`, `dexterity` |
| 西 Y | `&dマインド／ラック` | `PURPLE_DYE` | `INTELLIGENCE`（`ENCHANTED_BOOK`） / `LUCK`（`GOLD_NUGGET`） | `status`, `primary`, `intelligence`, `luck` |

### 強ノード

効果はすべて `FLAT` です。

| 位置・主に使うビルド | nodeId | PP | 表示名 | アイコン | 効果 | タグ |
|---|---|---|---|---|---|---|
| 北 主要・射撃 | `1084` | 2 | `&6狙撃の心得` | `FLETCHING_TABLE` | `ACCURACY` +3、`NORMAL_ATTACK_DAMAGE_INCREASE` +2 | `status`, `notable`, `accuracy`, `offense` |
| 東 主要・魔法 | `1081` | 2 | `&6詠唱の心得` | `ENCHANTING_TABLE` | `CAST_TIME_REDUCTION` +2、`MANA_COST_REDUCTION` +2、`MAX_MANA` +20 | `status`, `notable`, `astral`, `mana` |
| 南 主要・近接 | `1082` | 2 | `&6前衛の心得` | `HEAVY_CORE` | `SHIELD_BREAK` +1、`KNOCKBACK_RESISTANCE` +5、`MAX_HEALTH` +20 | `status`, `notable`, `shield`, `durability`, `health` |
| 西 主要・耐久 | `1083` | 2 | `&6守護の心得` | `NETHERITE_HELMET` | `MAGIC_DEFENSE` +4、`HP_REGEN` +1、`SUPPORT_POWER` +2 | `status`, `notable`, `defense`, `health`, `astral` |
| 北 出口・耐久 | `1501` | 1 | `&6頑丈の心得` | `DIAMOND_BLOCK` | `MAX_HEALTH` +30、`DEFENSE` +2 | `status`, `notable`, `health`, `defense`, `durability` |
| 東 出口・近接 | `1514` | 1 | `&6闘志の心得` | `GOLDEN_HORSE_ARMOR` | `NORMAL_ATTACK_DAMAGE_INCREASE` +2、`MAX_ENERGY` +10 | `status`, `notable`, `offense`, `energy` |
| 南 出口・魔法 | `1521` | 1 | `&6魔力の心得` | `COPPER_BULB` | `SKILL_DAMAGE_INCREASE` +2、`MP_REGEN` +1 | `status`, `notable`, `astral`, `mana`, `offense` |
| 西 出口・射撃 | `1494` | 1 | `&6集中の心得` | `SUNFLOWER` | `ACCURACY` +2、`ENERGY_REGEN` +1 | `status`, `notable`, `accuracy`, `energy` |

### 無料列のラック

| nodeId | PP | 効果 | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| `1054` | 0 | `LUCK / FLAT / 1` | `&dラック` | `GOLD_NUGGET` | `status`, `primary`, `luck` |

## 現存する職業ノードの共通表現

代表IDはスキルツリーの配置から選びます。

| カタログ ID | nodeId | 効果 | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| `status-swordsman-critical-ring` | `2674` | `CRITICAL_RATE / FLAT / 0.5` | `&dクリティカル` | `QUARTZ` | `status`, `offense` |
| `status-swordsman-super-critical-ring` | `2678` | `SUPER_CRITICAL_RATE / FLAT / 0.1` | `&d超星クリティカル` | `AMETHYST_SHARD` | `status`, `offense`, `astral` |
| `status-swordsman-max-shield-ring` | `2784` | `MAX_SHIELD / FLAT / 2` | `&bシールド` | `IRON_INGOT` | `status`, `defense`, `shield` |
| `status-ranged-attack-flat-1` | `2904` | `RANGED_ATTACK / FLAT / 1` | `&d射撃アタック` | `BOW` | `status`, `offense`, `wind` |
| `status-hunter-shield-break-ring` | `2664` | `SHIELD_BREAK / FLAT / 0.25` | `&bシールドブレイク` | `PRISMARINE_CRYSTALS` | `status`, `offense`, `shield` |
| `status-magic-attack-flat-1` | `3150` | `MAGIC_ATTACK / FLAT / 1` | `&d魔法アタック` | `BLAZE_ROD` | `status`, `offense`, `astral` |
| `skill-wizard-meteor` | `2260` | `skill` / `wizard_meteor` | `&cメテオ` | `GILDED_BLACKSTONE` | `offense`, `fire`, `ember` |
| `skill-wizard-self-heal` | `2261` | `skill` / `wizard_self_heal` | `&dセルフヒール` | `APPLE` | `defense` |
| `skill-wizard-elemental-prism` | `2262` | `skill` / `wizard_elemental_prism` | `&dエレメンタルプリズム` | `END_CRYSTAL` | `offense`, `element`, `fire`, `ice`, `lightning` |
| `skill-wizard-elemental-ball` | `2263` | `skill` / `wizard_elemental_ball` | `&dエレメンタルボール` | `WHITE_GLAZED_TERRACOTTA` | `offense`, `element` |
| `skill-wizard-prism-condition` | `2264` | `skill` / `wizard_prism_condition` | `&dプリズムコンディション` | `MAGENTA_CARPET` | `resource`, `mana`, `astral` |
| `skill-wizard-burn-meteor-strike` | `2265` | `skill` / `wizard_burn_meteor_strike` | `&cバーンメテオストライク` | `MAGMA_BLOCK` | `offense`, `fire`, `ember` |
| `skill-wizard-emulate-spark` | `2266` | `skill` / `wizard_emulate_spark` | `&eイミュレートスパーク` | `WHEAT` | `offense`, `lightning`, `shocked` |
| `skill-wizard-lightning-strike` | `2267` | `skill` / `wizard_lightning_strike` | `&eライトニングストライク` | `YELLOW_CANDLE` | `offense`, `lightning`, `shocked` |
| `status-paladin-holy-mana` | `3682` | MAX_MANA `FLAT +15` | `&bマナIII` | `AMETHYST_SHARD` | `status`, `resource`, `mana`, `azure` |
| `skill-paladin-defense-conversion` | `1522` | `skill / paladin_defense_conversion` | `&dディフェンスコンバージョン` | `WARDEN_SPAWN_EGG` | `defense` |
| `skill-paladin-holy-smite` | `1523` | `skill / paladin_holy_smite` | `&fホーリースマイト` | `WAXED_OXIDIZED_COPPER_LANTERN` | `weakness` |
| `skill-paladin-holy-field` | `1524` | `skill / paladin_holy_field` | `&fホーリーフィールド` | `IRON_TRAPDOOR` | `defense` |
| `skill-paladin-holy-smash` | `1525` | `skill / paladin_holy_smash` | `&fホーリースマッシュ` | `music_disc_tears` | `offense` |
| `skill-paladin-divine-chaser` | `1526` | `skill / paladin_divine_chaser` | `&fディバインチェイサー` | `BEACON` | `offense` |
| `skill-paladin-shield` | `1527` | `skill / paladin_shield` | `&fパラディンシールド` | `SHIELD` | `defense` |
| `skill-paladin-holy-control` | `1528` | `skill / paladin_holy_control` | `&fホーリーコントロール` | `COMPARATOR` | `light` |
| `skill-paladin-guard-convert` | `1529` | `skill / paladin_guard_convert` | `&bガードコンバート` | `RESPAWN_ANCHOR` | `defense` |
| `skill-paladin-shield-bash` | `1530` | `skill / paladin_shield_bash` | `&bシールドバッシュ` | `COPPER_GRATE` | `offense` |
| `skill-paladin-shield-impact` | `1531` | `skill / paladin_shield_impact` | `&bシールドインパクト` | `NETHERITE_BLOCK` | `offense`, `defense` |
| `skill-paladin-fortress` | `1532` | `skill / paladin_fortress` | `&3フォートレス` | `REINFORCED_DEEPSLATE` | `defense` |
| `skill-paladin-guardian-protect` | `1533` | `skill / paladin_guardian_protect` | `&bガーディアンプロテクト` | `GLOBE_BANNER_PATTERN` | `defense` |
| `skill-paladin-guardian-chain` | `1534` | `skill / paladin_guardian_chain` | `&3ガーディアンチェイン` | `LEAD` | `defense` |
| `skill-swordmaster-seijaku-issen` | `2402` | `skill` / `swordmaster_seijaku_issen` | `&b静寂一閃` | `DIAMOND_SWORD` | `offense`, `defense` |
| `skill-swordmaster-gale-reaper` | `2403` | `skill` / `swordmaster_gale_reaper` | `&b疾風抜刀` | `NETHERITE_HOE` | `offense` |
| `skill-swordmaster-crimson-drive` | `2404` | `skill` / `swordmaster_crimson_drive` | `&c紅蓮疾駆` | `FLINT_AND_STEEL` | `offense` |
| `skill-swordmaster-blade-tempest` | `2405` | `skill` / `swordmaster_blade_tempest` | `&f旋風剣舞` | `STONECUTTER` | `offense` |
| `skill-swordmaster-star-cleave` | `2406` | `skill` / `swordmaster_star_cleave` | `&e星砕き` | `GOLDEN_HOE` | `offense` |
| `skill-swordmaster-crescent-duet` | `2407` | `skill` / `swordmaster_crescent_duet` | `&d月影双斬` | `SOUL_TORCH` | `offense` |
| `skill-swordmaster-heartseeker` | `2408` | `skill` / `swordmaster_heartseeker` | `&6断命剣` | `IRON_BARS` | `offense` |
| `skill-swordmaster-riposte` | `2409` | `skill` / `swordmaster_riposte` | `&b返し刃` | `TINTED_GLASS` | `offense` |
| `skill-swordmaster-serene-mend` | `2410` | `skill` / `swordmaster_serene_mend` | `&a明鏡止水` | `CHORUS_FLOWER` | `resource`, `health` |
| `skill-swordmaster-thunder-line` | `2411` | `skill` / `swordmaster_thunder_line` | `&e雷鳴一文字` | `REDSTONE_TORCH` | `offense` |
| `skill-swordmaster-frost-bloom` | `2412` | `skill` / `swordmaster_frost_bloom` | `&b氷華円舞` | `BLUE_ICE` | `offense` |
| `skill-swordmaster-flame-lotus` | `2413` | `skill` / `swordmaster_flame_lotus` | `&c焔花咲き` | `FIRE_CORAL_FAN` | `offense` |
| `skill-swordmaster-trinity-edge` | `2414` | `skill` / `swordmaster_trinity_edge` | `&d三煌終刃` | `DRAGON_BREATH` | `offense` |
| `skill-swordmaster-vortex-edge` | `2415` | `skill` / `swordmaster_vortex_edge` | `&dヴォルテックスエッジ` | `HOPPER` | `offense` |
| `skill-swordmaster-mirage-retreat` | `2416` | `skill` / `swordmaster_mirage_retreat` | `&bミラージュリトリート` | `LIGHT_GRAY_STAINED_GLASS_PANE` | `offense` |
| `skill-swordmaster-overdrive` | `2417` | `skill` / `swordmaster_overdrive` | `&cオーバードライブ` | `LAVA_BUCKET` | `offense` |
| `skill-swordmaster-revenge-accel` | `2418` | `skill` / `swordmaster_revenge_accel` | `&eリヴェンジアクセル` | `RAISER_ARMOR_TRIM_SMITHING_TEMPLATE` | `offense` |
| `status-swordmaster-common-accuracy` | `2577` | ACCURACY `FLAT +0.5` | `&dエイム` | `SPYGLASS` | `status`, `offense`, `agility` |
| `status-swordmaster-sword-dance-critical` | `2674` | CRITICAL_RATE `FLAT +0.5` | `&dクリティカル` | `QUARTZ` | `status`, `offense` |
| `skill-sharpshooter-inheritance-mastery` | `2240` | `skill` / `sharpshooter_inheritance_mastery` | `&a継承の心得` | `SPECTRAL_ARROW` | `offense`, `wind` |
| `skill-sharpshooter-fire-arrow` | `2241` | `skill` / `sharpshooter_fire_arrow` | `&6ファイアアロー` | `FIRE_CORAL` | `offense`, `fire`, `burning` |
| `skill-sharpshooter-ice-arrow` | `2242` | `skill` / `sharpshooter_ice_arrow` | `&bアイスアロー` | `LIGHT_BLUE_DYE` | `offense`, `ice`, `frozen` |
| `skill-sharpshooter-heal-arrow-alpha` | `2255` | `skill` / `archer_heal_arrow_alpha` | `&aヒールアローα` | `GLOW_BERRIES` | `light` |
| `skill-sharpshooter-spreading-ambition` | `2257` | `skill` / `sharpshooter_spreading_ambition` | `&a拡散する野望` | `TORCHFLOWER_SEEDS` | `offense` |
| `skill-sharpshooter-phantom-shot` | `2258` | `skill` / `sharpshooter_phantom_shot` | `&5ファントムショット` | `GLOW_INK_SAC` | `offense`, `dark`, `astral` |
| `skill-archmage-celestial-circle` | `2389` | `skill` / `archmage_celestial_circle` | `&bセレスティアルサークル` | `LIGHT_BLUE_GLAZED_TERRACOTTA` | `astral` |
| `skill-archmage-heal-circle` | `2391` | `skill` / `archmage_heal_circle` | `&aヒールサークル` | `CACTUS_FLOWER` | `health` |
| `skill-archmage-bind-circle` | `2392` | `skill` / `archmage_bind_circle` | `&dバインドサークル` | `NETHER_WART_BLOCK` | `condition` |
| `skill-archmage-clear-circle` | `2393` | `skill` / `archmage_clear_circle` | `&bクリアサークル` | `WILDFLOWERS` | `condition` |
| `skill-archmage-astral-ray` | `2394` | `skill` / `archmage_astral_ray` | `&bアストラルレイ` | `PLAYER_HEAD` | `astral` |
| `skill-archmage-reborn-protect-circle` | `2395` | `skill` / `archmage_reborn_protect_circle` | `&6リボーンプロテクトサークル` | `TOTEM_OF_UNDYING` | `health` |
| `status-archmage-07-normal`（支援） | `3392` | MP_REGEN `FLAT +1` | `&dマナリジェネ` | `PRISMARINE_CRYSTALS` | `status`, `resource`, `mana`, `azure` |
| `status-archmage-14-normal`（攻撃） | `2674` | CRITICAL_RATE `FLAT +0.5` | `&dクリティカル` | `QUARTZ` | `status`, `offense` |
| `status-archmage-18-normal`（攻撃） | `2674` | CRITICAL_RATE `FLAT +0.5` | `&dクリティカル` | `QUARTZ` | `status`, `offense` |

## ファントムアーチャーの技能

| nodeId | スキルID | 表示名 | アイコン | タグ |
|:--|:--|:--|:--|:--|
| `2419` | `adventurer_blast_arrow` | `&fブラストアロー` | `FIREWORK_ROCKET` | `offense`, `dark` |
| `2420` | `adventurer_quick_shot` | `&fクイックショット` | `BOW` | `offense`, `dark` |
| `2421` | `hunter_fade_shot` | `&fフェイドショット` | `CROSSBOW` | `offense`, `dark` |
| `2422` | `hunter_arrow_rain` | `&aアローレイン` | `ARROW` | `offense`, `dark` |
| `2423` | `archer_air_shift` | `&bエアーシフト` | `WIND_CHARGE` | `offense`, `dark` |
| `2424` | `phantom_archer_shadow_stitch` | `&5シャドウステッチ` | `SCULK_SENSOR` | `offense`, `dark` |
| `2425` | `phantom_archer_soul_pierce` | `&5ソウルピアース` | `SCULK_CATALYST` | `offense`, `dark` |
| `2426` | `phantom_archer_dread_bloom` | `&5ドレッドブルーム` | `WITHER_ROSE` | `offense`, `dark` |
| `2427` | `phantom_archer_spectral_sentry` | `&5スペクトラルセントリー` | `SOUL_LANTERN` | `offense`, `dark` |
| `2428` | `phantom_archer_echo_volley` | `&5エコーボレー` | `SCULK_SHRIEKER` | `offense`, `dark` |
| `2429` | `phantom_archer_mist_retreat` | `&5ミストリトリート` | `LIGHT_GRAY_DYE` | `agility`, `defense`, `dark` |
| `2430` | `phantom_archer_curse_weaving` | `&5カースウィービング` | `SCULK_VEIN` | `condition`, `dark` |
| `2431` | `phantom_archer_spectral_attunement` | `&5スペクトラルアチューンメント` | `CALIBRATED_SCULK_SENSOR` | `resource`, `mana`, `astral` |
| `2432` | `phantom_archer_wraith_step` | `&5レイスステップ` | `PALE_OAK_LEAVES` | `agility`, `defense`, `dark` |
| `2540` | `phantom_archer_eclipse_shot` | `&5エクリプスショット` | `OBSIDIAN` | `offense`, `dark` |
| `2256` | `archer_heal_arrow_alpha` | `&aヒールアローα` | `GLOW_BERRIES` | `light` |
| `2259` | `sharpshooter_phantom_shot` | `&5ファントムショット` | `GLOW_INK_SAC` | `offense`, `dark`, `astral` |

### 現存する共通効果

| nodeId | 効果 | 表示名 | アイコン | タグ |
|:--|:--|:--|:--|:--|
| `2566` | MAX_ENERGY `FLAT +5` | `&dエナジーII` | `ENDER_PEARL` | `status`, `resource`, `energy` |

## カタログの更新規約

- 新しい能力を採用したときは、対応する node JSON と同じ変更でこの表に追加します。
- 既存能力の表示名、アイコン、タグ、コストを変更するときは、カタログの該当行と使用中の node JSON を同時に確認します。
- 同じ能力を職業別ノードへ置く場合も、このカタログの表現を使います。プレイヤーへ提示する役割、職業条件、配置構造の違いだけを理由に別の名称・アイコン・タグを作りません。
- このカタログは地域や座標を管理しません。地域・配置構造の方針は [[35-skilltree]]、最終座標と edge は `structures/*.json` を正本とします。

## Tier2職の追加ビルド技能

各職の象限に配置した27個のskill node。各1CPで、職業条件とskill masterの習得素材を維持する。

| nodeId | 職業 | スキル | skill ID | icon |
|:--|:--|:--|:--|:--|
| `2433` | パラディン | ブレストランス | `paladin_blessed_lance` | `QUARTZ_PILLAR` |
| `2434` | パラディン | ホーリーリプリーヴ | `paladin_holy_reprieve` | `WHITE_CANDLE` |
| `2435` | パラディン | ガーディアンブルワーク | `paladin_guardian_bulwark` | `IRON_DOOR` |
| `2436` | パラディン | ガーディアンリニューアル | `paladin_guardian_renewal` | `TURTLE_SCUTE` |
| `2438` | シャープシューター | ホライゾンブレイカー | `sharpshooter_piercing_line` | `POINTED_DRIPSTONE` |
| `2443` | シャープシューター | パラドックスボルト | `sharpshooter_thermal_break` | `ORANGE_GLAZED_TERRACOTTA` |
| `2444` | シャープシューター | フロストガーデン | `sharpshooter_glacial_trap` | `SNOW_BLOCK` |
| `2446` | シャープシューター | リフレインアロー | `sharpshooter_ricochet_arrow` | `SMALL_AMETHYST_BUD` |
| `2449` | ウィザード | シンダーランス | `wizard_cinder_lance` | `ORANGE_CANDLE` |
| `2450` | ウィザード | ライムノヴァ | `wizard_rime_nova` | `BLUE_CANDLE` |
| `2451` | ウィザード | ストームチェイン | `wizard_storm_chain` | `LIGHTNING_ROD` |
| `2452` | ウィザード | トライアドコンバージェンス | `wizard_triad_convergence` | `PURPLE_GLAZED_TERRACOTTA` |
| `2453` | ウィザード | アーケインランス | `wizard_arcane_lance` | `MEDIUM_AMETHYST_BUD` |
| `2454` | ウィザード | アーケインオーバーロード | `wizard_arcane_overload` | `CRYING_OBSIDIAN` |
| `2455` | ウィザード | マナサイフォン | `wizard_mana_siphon` | `CLOSED_EYEBLOSSOM` |
| `2456` | ウィザード | プリズマティックダート | `wizard_prismatic_dart` | `MAGENTA_CANDLE` |
| `2457` | ウィザード | マナヴェール | `wizard_mana_veil` | `PURPLE_CANDLE` |
| `2458` | アークメイジ | イージスサークル | `archmage_aegis_circle` | `CALCITE` |
| `2459` | アークメイジ | リニューアルサークル | `archmage_renewal_circle` | `CHISELED_QUARTZ_BLOCK` |
| `2460` | アークメイジ | ヴィガーサークル | `archmage_vigor_circle` | `PURPUR_PILLAR` |
| `2461` | アークメイジ | ステイシスサークル | `archmage_stasis_circle` | `BLUE_STAINED_GLASS_PANE` |
| `2462` | アークメイジ | リパルションサークル | `archmage_repulsion_circle` | `BUDDING_AMETHYST` |
| `2463` | アークメイジ | メテオサークル | `archmage_meteor_circle` | `SMOOTH_QUARTZ` |
| `2464` | アークメイジ | スターフォール | `archmage_starfall` | `PRISMARINE_BRICKS` |
| `2465` | アークメイジ | アストラルスピア | `archmage_astral_spear` | `LARGE_AMETHYST_BUD` |
| `2466` | アークメイジ | オービタルヴォレー | `archmage_orbital_volley` | `OPEN_EYEBLOSSOM` |
| `2467` | アークメイジ | グラビティノヴァ | `archmage_gravity_nova` | `CHISELED_DEEPSLATE` |

## スキルツリーのハンター・メイジ

同じ効果の小ノードはソードマンを含む採用済みの表現を共有します。以下は今回追加した表示です。道標は各象限の2つの出口に同じ表示を使います。

### 共通・専門の小ノード

| 役割 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| 小 | 3021, 3034, 3037, 3049, 3050, 3051, 3054, 3055, 3056, 3057, 3061, 3063, 3064, 3068, 3070, 3074, 3075, 3090, 3098, 3111, 3121, 3130, 3135 | ENERGY_COST_REDUCTION +0.2 | `&dエナジーセーブ` | `BAMBOO` | `status`, `resource`, `energy` |
| 小 | 3027, 3036, 3048, 3159, 3164, 3183, 3219, 3224, 3243, 3267, 3276, 3288, 3289, 3339, 3344, 3363 | MANA_COST_REDUCTION +0.2 | `&dマナセーブ` | `INK_SAC` | `status`, `resource`, `mana` |
| 小 | 3081, 3094, 3097, 3114, 3116, 3118, 3120, 3127, 3128, 3131, 3132, 3133, 3134, 3137 | EVASION +0.2 | `&dドッジ` | `FERN` | `status`, `agility`, `wind` |
| 小 | 3141, 3143, 3154, 3157, 3174, 3176, 3178, 3191, 3194, 3195 | FIRE_DAMAGE_INCREASE +0.2 | `&dファイアダメージ` | `CHARCOAL` | `status`, `offense`, `fire` |
| 小 | 3144, 3155, 3162, 3163, 3180, 3204, 3215, 3222, 3223, 3240, 3261, 3274, 3277, 3282, 3283, 3287, 3294, 3296, 3297, 3304, 3313, 3314, 3324, 3335, 3342, 3343, 3360 | CAST_TIME_REDUCTION +0.2 | `&dクイックキャスト` | `WRITABLE_BOOK` | `status`, `intelligence`, `mana` |
| 小 | 3147, 3156, 3168, 3169, 3177, 3184, 3189, 3193, 3197 | FIRE_PENETRATION +0.1 | `&dファイアピアス` | `BLAZE_POWDER` | `status`, `offense`, `fire` |
| 小 | 3201, 3203, 3214, 3217, 3234, 3236, 3237, 3251, 3254, 3255 | LIGHTNING_DAMAGE_INCREASE +0.2 | `&dサンダーダメージ` | `LIGHTNING_ROD` | `status`, `offense`, `lightning` |
| 小 | 3207, 3216, 3228, 3229, 3230, 3238, 3244, 3253, 3257 | LIGHTNING_PENETRATION +0.1 | `&dサンダーピアス` | `COPPER_INGOT` | `status`, `offense`, `lightning` |
| 小 | 3321, 3323, 3334, 3337, 3354, 3356, 3358, 3371, 3374, 3375 | ICE_DAMAGE_INCREASE +0.2 | `&dアイスダメージ` | `ICE` | `status`, `offense`, `ice` |
| 小 | 3327, 3336, 3348, 3349, 3357, 3364, 3369, 3373, 3377 | ICE_PENETRATION +0.1 | `&dアイスピアス` | `PRISMARINE_SHARD` | `status`, `offense`, `ice` |

### ハンターの主要ノード・キーストーン・道標

| 役割 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW N1 | 2913 | ACCURACY +0.6、SHIELD_BREAK +0.25 | `&6盾縫い` | `SPECTRAL_ARROW` | `status`, `notable`, `shield`, `offense` |
| NW N2 | 2920 | ACCURACY +0.6、RANGED_DEFENSE_PENETRATION_RATE +0.3 | `&6継ぎ目狙い` | `SPYGLASS` | `status`, `notable`, `shield`, `offense` |
| NW N3 | 2926 | RANGED_ATTACK +1、SHIELD_BREAK +0.25 | `&6返しの矢尻` | `FLINT` | `status`, `notable`, `shield`, `offense` |
| NW N4 | 2932 | MAX_ENERGY +4、NORMAL_ATTACK_DAMAGE_INCREASE +0.6 | `&6弦の張力` | `STRING` | `status`, `notable`, `shield`, `offense` |
| NW N5 | 2939 | RANGED_DEFENSE_PENETRATION_RATE +0.2、SHIELD_BREAK +0.25 | `&6甲割りの矢` | `CROSSBOW` | `status`, `notable`, `shield`, `offense` |
| NW N6 | 2945 | ACCURACY +0.5、KNOCKBACK_RESISTANCE +1.3、MAX_MANA +7 | `&6残心の構え` | `TRIPWIRE_HOOK` | `status`, `notable`, `shield`, `offense` |
| NW K | 2956 | MOVEMENT_SPEED -2、RANGED_DEFENSE_PENETRATION_RATE +0.4、SHIELD_BREAK +0.3 | `&c重鏃の代償` | `IRON_NUGGET` | `status`, `keystone`, `shield`, `offense` |
| NW G | 2958, 2960 | MAX_ENERGY +3、RANGED_DEFENSE_PENETRATION_RATE +0.1 | `&b穿甲の道標` | `GRAY_BANNER` | `status`, `gateway`, `shield`, `offense` |
| NE N1 | 2973 | ACCURACY +0.6 | `&6鷹羽の照準` | `SPYGLASS` | `status`, `notable`, `dexterity`, `accuracy` |
| NE N2 | 2980 | CRITICAL_RATE +0.5、RANGED_ATTACK +1 | `&6弦音の呼吸` | `BOW` | `status`, `notable`, `dexterity`, `accuracy` |
| NE N3 | 2986 | ACCURACY +0.5、CRITICAL_DAMAGE +1 | `&6矢羽研ぎ` | `FEATHER` | `status`, `notable`, `dexterity`, `accuracy` |
| NE N4 | 2992 | ACCURACY +0.5、NORMAL_ATTACK_DAMAGE_INCREASE +0.8 | `&6静止射撃` | `ARROW` | `status`, `notable`, `dexterity`, `accuracy` |
| NE N5 | 2999 | CRITICAL_DAMAGE +1、CRITICAL_RATE +0.5 | `&6急所射ち` | `SPECTRAL_ARROW` | `status`, `notable`, `dexterity`, `accuracy` |
| NE N6 | 3005 | MAX_ENERGY +4 | `&6追い矢` | `CROSSBOW` | `status`, `notable`, `dexterity`, `accuracy` |
| NE K | 3016 | CRITICAL_DAMAGE +2、CRITICAL_RATE +0.5、MOVEMENT_SPEED -3 | `&c狙い澄ます静寂` | `TARGET` | `status`, `keystone`, `dexterity`, `accuracy` |
| NE G | 3018, 3020 | ACCURACY +0.5、MAX_MANA +6 | `&b鷹羽の道標` | `WHITE_BANNER` | `status`, `gateway`, `dexterity`, `accuracy` |
| SW N1 | 3033 | ENERGY_COST_REDUCTION +0.3 | `&6息を整える` | `BAMBOO` | `status`, `notable`, `energy`, `resource` |
| SW N2 | 3040 | MAX_ENERGY +5 | `&6矢筒の備え` | `BUNDLE` | `status`, `notable`, `energy`, `resource` |
| SW N3 | 3046 | ACCURACY +0.8、SUPPORT_POWER +1 | `&6余息の手当` | `HONEY_BOTTLE` | `status`, `notable`, `energy`, `resource` |
| SW N4 | 3052 | ENERGY_REGEN +1、MAX_MANA +5 | `&6静かな脈動` | `HEART_OF_THE_SEA` | `status`, `notable`, `energy`, `resource` |
| SW N5 | 3059 | SKILL_DAMAGE_INCREASE +0.8 | `&6長弓の呼吸` | `BOW` | `status`, `notable`, `energy`, `resource` |
| SW N6 | 3065 | MANA_COST_REDUCTION +0.2、MAX_ENERGY +3 | `&6旅人の水筒` | `GLASS_BOTTLE` | `status`, `notable`, `energy`, `resource` |
| SW K | 3076 | CRITICAL_RATE -0.9、ENERGY_COST_REDUCTION +0.2、ENERGY_REGEN +1 | `&c深呼の誓い` | `NAUTILUS_SHELL` | `status`, `keystone`, `energy`, `resource` |
| SW G | 3078, 3080 | MAX_HEALTH +6 | `&b深息の道標` | `CYAN_BANNER` | `status`, `gateway`, `energy`, `resource` |
| SE N1 | 3093 | EVASION +0.2、MOVEMENT_SPEED +1 | `&6軽足の構え` | `LEATHER_BOOTS` | `status`, `notable`, `agility`, `wind` |
| SE N2 | 3100 | MAX_ENERGY +5 | `&6踵返し` | `RABBIT_FOOT` | `status`, `notable`, `agility`, `wind` |
| SE N3 | 3106 | ACCURACY +0.5、MOVEMENT_SPEED +1 | `&6横風の歩法` | `FEATHER` | `status`, `notable`, `agility`, `wind` |
| SE N4 | 3112 | EVASION +0.2、MAGIC_DEFENSE +1 | `&6伏せ身` | `FERN` | `status`, `notable`, `agility`, `wind` |
| SE N5 | 3119 | EVASION +0.3 | `&6跳び退き` | `SLIME_BALL` | `status`, `notable`, `agility`, `wind` |
| SE N6 | 3125 | KNOCKBACK_RESISTANCE +1、MAX_ENERGY +3 | `&6着地の呼吸` | `HAY_BLOCK` | `status`, `notable`, `agility`, `wind` |
| SE K | 3136 | EVASION +0.2、MAX_HEALTH -7、MOVEMENT_SPEED +1 | `&c身軽な狩装` | `ELYTRA` | `status`, `keystone`, `agility`, `wind` |
| SE G | 3138, 3140 | MAX_MANA +6、MOVEMENT_SPEED +1 | `&b風避の道標` | `LIME_BANNER` | `status`, `gateway`, `agility`, `wind` |

### メイジの主要ノード・キーストーン・道標

| 役割 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW N1 | 3153 | FIRE_DAMAGE_INCREASE +0.2、MAX_MANA +5 | `&6火種拾い` | `FIRE_CHARGE` | `status`, `notable`, `fire`, `element` |
| NW N2 | 3160 | ACCURACY +0.8、FIRE_PENETRATION +0.1 | `&6赤熱の文様` | `CHARCOAL` | `status`, `notable`, `fire`, `element` |
| NW N3 | 3166 | FIRE_DAMAGE_INCREASE +0.2、MAGIC_ATTACK +1 | `&6燃えさしの杖` | `BLAZE_POWDER` | `status`, `notable`, `fire`, `element` |
| NW N4 | 3172 | CAST_TIME_REDUCTION +0.2、FIRE_DAMAGE_INCREASE +0.2 | `&6焔の綴り` | `MAGMA_CREAM` | `status`, `notable`, `fire`, `element` |
| NW N5 | 3179 | FIRE_PENETRATION +0.1、FIRE_RESISTANCE +0.7 | `&6余燼の輪` | `CAMPFIRE` | `status`, `notable`, `fire`, `element` |
| NW N6 | 3185 | FIRE_RESISTANCE +0.7、MANA_COST_REDUCTION +0.2 | `&6炭火の瞑想` | `BLAZE_ROD` | `status`, `notable`, `fire`, `element` |
| NW K | 3196 | FIRE_DAMAGE_INCREASE +0.2、FIRE_PENETRATION +0.1、MAX_HEALTH -7 | `&c焼命の炉` | `LAVA_BUCKET` | `status`, `keystone`, `fire`, `element` |
| NW G | 3198, 3200 | FIRE_PENETRATION +0.1、MAX_MANA +5 | `&b残火の道標` | `RED_BANNER` | `status`, `gateway`, `fire`, `element` |
| NE N1 | 3213 | LIGHTNING_DAMAGE_INCREASE +0.2、MAX_MANA +5 | `&6導雷の印` | `LIGHTNING_ROD` | `status`, `notable`, `lightning`, `element` |
| NE N2 | 3220 | ACCURACY +0.8、LIGHTNING_PENETRATION +0.1 | `&6銅線の術式` | `COPPER_INGOT` | `status`, `notable`, `lightning`, `element` |
| NE N3 | 3226 | LIGHTNING_DAMAGE_INCREASE +0.2、MAGIC_ATTACK +1 | `&6閃光の杖` | `GLOWSTONE_DUST` | `status`, `notable`, `lightning`, `element` |
| NE N4 | 3232 | CAST_TIME_REDUCTION +0.3、LIGHTNING_DAMAGE_INCREASE +0.2 | `&6瞬刻の詠唱` | `CLOCK` | `status`, `notable`, `lightning`, `element` |
| NE N5 | 3239 | LIGHTNING_PENETRATION +0.1、LIGHTNING_RESISTANCE +0.7 | `&6雷光の輪` | `GLOWSTONE` | `status`, `notable`, `lightning`, `element` |
| NE N6 | 3245 | LIGHTNING_RESISTANCE +0.7、MANA_COST_REDUCTION +0.2 | `&6帯電の瞑想` | `END_ROD` | `status`, `notable`, `lightning`, `element` |
| NE K | 3256 | LIGHTNING_DAMAGE_INCREASE +0.2、LIGHTNING_PENETRATION +0.1、MAX_HEALTH -7 | `&c奔雷の契り` | `COPPER_BLOCK` | `status`, `keystone`, `lightning`, `element` |
| NE G | 3258, 3260 | LIGHTNING_PENETRATION +0.1、MAX_MANA +5 | `&b走雷の道標` | `YELLOW_BANNER` | `status`, `gateway`, `lightning`, `element` |
| SW N1 | 3273 | MAX_MANA +6 | `&6星図の読解` | `BOOK` | `status`, `notable`, `intelligence`, `mana` |
| SW N2 | 3280 | MANA_COST_REDUCTION +0.3 | `&6余白の術式` | `PAPER` | `status`, `notable`, `intelligence`, `mana` |
| SW N3 | 3286 | CAST_TIME_REDUCTION +0.3 | `&6二重筆記` | `WRITABLE_BOOK` | `status`, `notable`, `intelligence`, `mana` |
| SW N4 | 3292 | MAX_ENERGY +4 | `&6流れる魔墨` | `INK_SAC` | `status`, `notable`, `intelligence`, `mana` |
| SW N5 | 3299 | SKILL_DAMAGE_INCREASE +0.6 | `&6術式の推敲` | `ENCHANTED_BOOK` | `status`, `notable`, `intelligence`, `mana` |
| SW N6 | 3305 | ACCURACY +0.6 | `&6静夜の書見` | `LANTERN` | `status`, `notable`, `intelligence`, `mana` |
| SW K | 3316 | MAGIC_ATTACK +1、MAX_HEALTH -7、MP_REGEN +1 | `&c身を削る魔筆` | `FEATHER` | `status`, `keystone`, `intelligence`, `mana` |
| SW G | 3318, 3320 | MAX_MANA +6 | `&b星筆の道標` | `PURPLE_BANNER` | `status`, `gateway`, `intelligence`, `mana` |
| SE N1 | 3333 | ICE_DAMAGE_INCREASE +0.2、MAX_MANA +5 | `&6霜花の印` | `SNOWBALL` | `status`, `notable`, `ice`, `element` |
| SE N2 | 3340 | ACCURACY +0.8、ICE_PENETRATION +0.1 | `&6氷晶の文様` | `ICE` | `status`, `notable`, `ice`, `element` |
| SE N3 | 3346 | ICE_DAMAGE_INCREASE +0.2、MAGIC_ATTACK +1 | `&6薄明の氷杖` | `PACKED_ICE` | `status`, `notable`, `ice`, `element` |
| SE N4 | 3352 | ICE_DAMAGE_INCREASE +0.2、MAGIC_DEFENSE +1 | `&6氷衣の詠唱` | `BLUE_ICE` | `status`, `notable`, `ice`, `element` |
| SE N5 | 3359 | ICE_PENETRATION +0.1、ICE_RESISTANCE +0.7 | `&6凍土の輪` | `SNOW_BLOCK` | `status`, `notable`, `ice`, `element` |
| SE N6 | 3365 | ICE_RESISTANCE +0.7、MANA_COST_REDUCTION +0.2 | `&6雪間の瞑想` | `POWDER_SNOW_BUCKET` | `status`, `notable`, `ice`, `element` |
| SE K | 3376 | ICE_DAMAGE_INCREASE +0.2、ICE_PENETRATION +0.1、MOVEMENT_SPEED -2 | `&c銀氷の繭` | `PRISMARINE_CRYSTALS` | `status`, `keystone`, `ice`, `element` |
| SE G | 3378, 3380 | ICE_PENETRATION +0.1、MAX_MANA +5 | `&b霜壁の道標` | `LIGHT_BLUE_BANNER` | `status`, `gateway`, `ice`, `element` |

## スキルツリーの二次職

効果はすべて `status / FLAT`、各1CPです。小ノードは全効果と数値が一致する既存表示を再利用します。共通の新規表示は代表IDを1つ挙げ、全割り当ては各職の設計JSONに収録しています。特殊ノードは象限内のスロット名で配置を照合できます。

### 共通・専門の小ノード

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| 小（代表） | 3389 | MAX_ENERGY +8 | `&dエナジーIII` | `HONEY_BOTTLE` | status、energy |
| 小（代表） | 3390 | MELEE_DEFENSE_PENETRATION_RATE +0.2 | `&d近接ピアス` | `FLINT` | status、offense |
| 小（代表） | 3397 | HP_REGEN +0.5 | `&dライフリジェネ` | `GLOW_BERRIES` | status、health |
| 小（代表） | 3403 | ENERGY_REGEN +1 | `&dエナジーリジェネ` | `BAMBOO` | status、energy |
| 小（代表） | 3478 | MELEE_ATTACK +1 | `&d近接アタック` | `IRON_SWORD` | status、strength |
| 小（代表） | 3506 | SHIELD_BREAK +0.5 | `&dシールドブレイクII` | `BRICK` | status、shield |
| 小（代表） | 3632 | MAX_SHIELD +4 | `&dシールドII` | `SHIELD` | status、shield |
| 小（代表） | 3634 | SUPPORT_POWER +1 | `&dサポートパワー` | `BELL` | status、light |
| 小（代表） | 3647 | SHIELD_RECHARGE_REDUCTION +0.2 | `&dクイックリチャージ` | `PRISMARINE_CRYSTALS` | status、shield |
| 小（代表） | 3656 | HEALING_INCREASE +0.5 | `&dヒールパワー` | `GHAST_TEAR` | status、health |
| 小（代表） | 3748 | BUFF_DURATION_INCREASE +0.4 | `&dバフタイム` | `GLOWSTONE_DUST` | status、light |
| 小（代表） | 3768 | DAMAGE_REDUCTION_RATE +0.2 | `&dダメージカット` | `IRON_BLOCK` | status、defense |
| 小（代表） | 4007 | ATTACK_SPEED +2 | `&dアタックスピード` | `FEATHER` | status、agility |
| 小（代表） | 4014 | ENERGY_COST_REDUCTION +0.5 | `&dエナジーセーブII` | `HONEY_BOTTLE` | status、energy |
| 小（代表） | 4109 | COOLDOWN_REDUCTION +0.2 | `&dクールダウン` | `CLOCK` | status、resource |
| 小（代表） | 4387 | RANGED_DEFENSE_PENETRATION_RATE +0.1 | `&d射撃ピアス` | `SPECTRAL_ARROW` | status、accuracy |
| 小（代表） | 4518 | SHOCKED_APPLY_CHANCE +0.1 | `&dショック` | `LIGHTNING_ROD` | status、shocked |
| 小（代表） | 4640 | MANA_COST_REDUCTION +0.3 | `&dマナセーブII` | `LAPIS_LAZULI` | status、mana |
| 小（代表） | 4890 | BLINDNESS_APPLY_CHANCE +0.1 | `&dブラインド` | `INK_SAC` | status、blindness |
| 小（代表） | 4891 | CONDITION_DURATION_INCREASE +0.1 | `&dデバフタイム` | `ECHO_SHARD` | status、condition |
| 小（代表） | 4894 | WEAKNESS_APPLY_CHANCE +0.1 | `&dウィークネス` | `COBWEB` | status、weakness |
| 小（代表） | 5768 | CAST_TIME_REDUCTION +0.3 | `&dクイックキャストII` | `WRITABLE_BOOK` | status、mana |
| 小（代表） | 5385 | MAGIC_DEFENSE_PENETRATION_RATE +0.1 | `&d魔法ピアス` | `AMETHYST_SHARD` | status、intelligence |
| 小（代表） | 5890 | NONE_DAMAGE_INCREASE +0.2 | `&d無属性ダメージ` | `QUARTZ` | status、starlight |
| 小（代表） | 6026 | RANGED_DEFENSE +1 | `&d射撃ガード` | `SHIELD` | status、defense |

### パラディンの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 3388 | SKILL_DAMAGE_INCREASE +0.7、STRENGTH +1 | `&6白刃の聖印` | `GOLDEN_SWORD` | status、notable、light |
| NW I19 | 3402 | ACCURACY +0.6、MELEE_DEFENSE_PENETRATION_RATE +0.3 | `&6光槍の穂先` | `END_ROD` | status、notable、light |
| NW O7 | 3415 | MP_REGEN +1.3、SKILL_DAMAGE_INCREASE +0.5 | `&6掲げた銀剣` | `IRON_INGOT` | status、notable、light |
| NW O14 | 3422 | ACCURACY +0.6、CRITICAL_RATE +1 | `&6光冠の騎手` | `GOLDEN_HELMET` | status、notable、light |
| NW O21 | 3429 | CRITICAL_DAMAGE +1.9、MAX_MANA +5 | `&6最後の聖詠` | `WRITTEN_BOOK` | status、notable、light |
| NW W1_3 | 3440 | CRITICAL_RATE +1、MAX_MANA +5 | `&6鐘楼の剣士` | `BELL` | status、notable、light |
| NW W2_3 | 3449 | HP_REGEN +0.7、MAX_HEALTH +7、SKILL_DAMAGE_INCREASE +0.6 | `&6暁を告げる刃` | `IRON_SWORD` | status、notable、light |
| NW W3_3 | 3458 | CRITICAL_DAMAGE +1.9、CRITICAL_RATE +1.4 | `&6審理の眼` | `ENDER_EYE` | status、notable、light |
| NW W4_3 | 3467 | MAX_ENERGY +3、SKILL_DAMAGE_INCREASE +0.5 | `&6白炎の刀身` | `QUARTZ` | status、notable、light |
| NW W5_3 | 3476 | MELEE_DEFENSE_PENETRATION_RATE +0.4、STRENGTH +1 | `&6断罪の切先` | `DIAMOND_SWORD` | status、notable、light |
| NW GL | 3499 | MAX_MANA +5、SKILL_DAMAGE_INCREASE +0.5 | `&b暁鐘の門` | `BELL` | status、gateway、light |
| NW GH | 3501 | MELEE_DEFENSE_PENETRATION_RATE +0.2、STRENGTH +1 | `&b銀剣の門` | `IRON_DOOR` | status、gateway、light |
| NW K1 | 3503 | DEFENSE -2、MELEE_DEFENSE_PENETRATION_RATE +0.2、SKILL_DAMAGE_INCREASE +1.3 | `&c殉光の宣誓` | `NETHER_STAR` | status、keystone、light |
| NW K2 | 3505 | CRITICAL_DAMAGE +2.9、CRITICAL_RATE +2.8、MAX_HEALTH -8 | `&c血墨の判決` | `WITHER_ROSE` | status、keystone、light |
| NE I5 | 3513 | MAX_ENERGY +3、MP_REGEN +1.5、SHIELD_BREAK +0.92 | `&6打盾の踏切` | `IRON_BOOTS` | status、notable、shield |
| NE I19 | 3527 | SHIELD_BREAK +1.39、STRENGTH +1 | `&6楔打ちの盾` | `SHIELD` | status、notable、shield |
| NE O7 | 3540 | KNOCKBACK_RESISTANCE +1、MELEE_DEFENSE +1 | `&6密列の盾面` | `SHIELD` | status、notable、shield |
| NE O14 | 3547 | HP_REGEN +0.7、MAX_HEALTH +7、SHIELD_BREAK +0.83 | `&6割石の構え` | `ANVIL` | status、notable、shield |
| NE O21 | 3554 | SHIELD_BREAK +0.55、STRENGTH +1 | `&6押し返す腕力` | `PISTON` | status、notable、shield |
| NE W1_3 | 3565 | NORMAL_ATTACK_DAMAGE_INCREASE +0.5、SHIELD_BREAK +0.46 | `&6盾縁の鋲` | `IRON_NUGGET` | status、notable、shield |
| NE W2_3 | 3574 | KNOCKBACK_RESISTANCE +1、SHIELD_BREAK +0.92 | `&6崩陣の肩当て` | `IRON_CHESTPLATE` | status、notable、shield |
| NE W3_3 | 3583 | AGILITY +1、SHIELD_BREAK +0.74 | `&6突貫の足鎧` | `CHAINMAIL_BOOTS` | status、notable、shield |
| NE W4_3 | 3592 | ACCURACY +0.5、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6鐘打ちの手甲` | `BRICK` | status、notable、shield |
| NE W5_3 | 3601 | ENERGY_REGEN +1、SHIELD_BREAK +0.64 | `&6踏破の拍子` | `NOTE_BLOCK` | status、notable、shield |
| NE GL | 3624 | MAX_MANA +9、SHIELD_BREAK +0.37 | `&b盾鋲の門` | `IRON_DOOR` | status、gateway、shield |
| NE GH | 3626 | KNOCKBACK_RESISTANCE +1.6、MAX_ENERGY +3 | `&b先鋒の門` | `OAK_FENCE_GATE` | status、gateway、shield |
| NE K1 | 3628 | KNOCKBACK_RESISTANCE +1.6、MAX_SHIELD -8、SHIELD_BREAK +1.67 | `&c破門槌の誓い` | `MACE` | status、keystone、shield |
| NE K2 | 3630 | DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1.3、SHIELD_BREAK +0.74 | `&c盾騎の猛進` | `RAVAGER_SPAWN_EGG` | status、keystone、shield |
| SW I5 | 3638 | ACCURACY +0.8、MAX_MANA +5、SUPPORT_POWER +2 | `&6加護の詠句` | `BOOK` | status、notable、light |
| SW I19 | 3652 | MAX_SHIELD +4、SUPPORT_POWER +1 | `&6聖堂の結界` | `SEA_LANTERN` | status、notable、light |
| SW O7 | 3665 | HEALING_INCREASE +0.8、SUPPORT_POWER +2 | `&6祝詞の余韻` | `WRITABLE_BOOK` | status、notable、light |
| SW O14 | 3672 | MAX_SHIELD +4、SHIELD_RECHARGE_REDUCTION +0.4 | `&6薄明の聖障` | `GLASS` | status、notable、light |
| SW O21 | 3679 | HEALING_INCREASE +1.2、HP_REGEN +0.7、MAX_HEALTH +7 | `&6施療の銀杯` | `FLOWER_POT` | status、notable、light |
| SW W1_3 | 3690 | HEALING_INCREASE +1、MP_REGEN +1.3 | `&6泉守の燭台` | `WHITE_CANDLE` | status、notable、light |
| SW W2_3 | 3699 | MAX_SHIELD +3、SHIELD_RECHARGE_REDUCTION +0.3 | `&6光盾の継ぎ目` | `PRISMARINE_SHARD` | status、notable、light |
| SW W3_3 | 3708 | ENERGY_REGEN +1、SUPPORT_POWER +2 | `&6聖歌の息継ぎ` | `GOAT_HORN` | status、notable、light |
| SW W4_3 | 3717 | HEALING_INCREASE +1、SUPPORT_POWER +1 | `&6祈りの掌` | `GHAST_TEAR` | status、notable、light |
| SW W5_3 | 3726 | MAX_MANA +5、MAX_SHIELD +2 | `&6祭壇の水脈` | `WATER_BUCKET` | status、notable、light |
| SW GL | 3749 | MAX_MANA +5、SUPPORT_POWER +3 | `&b白鐘の門` | `BELL` | status、gateway、light |
| SW GH | 3751 | MAX_SHIELD +3、SHIELD_RECHARGE_REDUCTION +0.4 | `&b聖盾の門` | `IRON_DOOR` | status、gateway、light |
| SW K1 | 3753 | ATTACK -2、MAX_SHIELD +5、SUPPORT_POWER +3 | `&c誓願の大祭壇` | `BEACON` | status、keystone、light |
| SW K2 | 3755 | HEALING_INCREASE +1.8、MAX_HEALTH -9、MAX_SHIELD +3 | `&c命を編む結界` | `TOTEM_OF_UNDYING` | status、keystone、light |
| SE I5 | 3763 | DAMAGE_REDUCTION_RATE +0.3、MAX_HEALTH +5 | `&6前衛の庇護` | `SHIELD` | status、notable、defense |
| SE I19 | 3777 | DEFENSE +1、KNOCKBACK_RESISTANCE +1.1 | `&6鎖帷子の支柱` | `CHAINMAIL_CHESTPLATE` | status、notable、defense |
| SE O7 | 3790 | ACCURACY +0.5、DAMAGE_REDUCTION_RATE +0.4 | `&6壁際の歩哨` | `IRON_BOOTS` | status、notable、defense |
| SE O14 | 3797 | KNOCKBACK_RESISTANCE +1.6、MAX_HEALTH +5 | `&6城門のかんぬき` | `IRON_BARS` | status、notable、defense |
| SE O21 | 3804 | DAMAGE_REDUCTION_RATE +0.5、MAGIC_DEFENSE +1 | `&6守将の肩甲` | `IRON_CHESTPLATE` | status、notable、defense |
| SE W1_3 | 3815 | HEALING_INCREASE +0.8、MP_REGEN +1.3 | `&6見張り塔の灯` | `LANTERN` | status、notable、defense |
| SE W2_3 | 3824 | MELEE_DEFENSE +1、VITALITY +1 | `&6戦列の礎` | `STONE_BRICKS` | status、notable、defense |
| SE W3_3 | 3833 | DAMAGE_REDUCTION_RATE +0.3、SUPPORT_POWER +1 | `&6身代わりの腕章` | `WHITE_BANNER` | status、notable、defense |
| SE W4_3 | 3842 | HEALING_INCREASE +1、HP_REGEN +0.6 | `&6返り血の手当` | `RED_DYE` | status、notable、defense |
| SE W5_3 | 3851 | KNOCKBACK_RESISTANCE +1、MAX_ENERGY +6 | `&6救援の合図` | `GOAT_HORN` | status、notable、defense |
| SE GL | 3874 | KNOCKBACK_RESISTANCE +1.2、MAX_MANA +8 | `&b番兵の門` | `OAK_FENCE_GATE` | status、gateway、defense |
| SE GH | 3876 | HEALING_INCREASE +0.7、SUPPORT_POWER +2 | `&b守将の門` | `IRON_DOOR` | status、gateway、defense |
| SE K1 | 3878 | DAMAGE_REDUCTION_RATE +1、KNOCKBACK_RESISTANCE +1、SKILL_DAMAGE_INCREASE -1.4 | `&c身を挺す誓約` | `TOTEM_OF_UNDYING` | status、keystone、defense |
| SE K2 | 3880 | AGILITY -1、HEALING_INCREASE +1.8、MAX_HEALTH +6 | `&c不動の救護陣` | `BEACON` | status、keystone、defense |

### ソードマスターの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 3888 | ACCURACY +0.5、CRITICAL_RATE +1.2 | `&6急所を読む目` | `SPYGLASS` | status、notable、strength |
| NW I19 | 3902 | MELEE_DEFENSE_PENETRATION_RATE +0.3、STRENGTH +1 | `&6鎧通しの切先` | `IRON_SWORD` | status、notable、strength |
| NW O7 | 3915 | CRITICAL_DAMAGE +1.3、STRENGTH +1 | `&6砥石の教え` | `GRINDSTONE` | status、notable、strength |
| NW O14 | 3922 | COOLDOWN_REDUCTION +0.3、CRITICAL_RATE +1.1 | `&6白鞘の残心` | `IRON_INGOT` | status、notable、strength |
| NW O21 | 3929 | HP_REGEN +0.7、MAX_HEALTH +8、MELEE_DEFENSE_PENETRATION_RATE +0.3 | `&6一打の重心` | `ANVIL` | status、notable、strength |
| NW W1_3 | 3940 | CRITICAL_DAMAGE +1.3、SKILL_DAMAGE_INCREASE +0.7 | `&6霞を断つ刃` | `QUARTZ` | status、notable、strength |
| NW W2_3 | 3949 | CRITICAL_RATE +0.8、MAX_ENERGY +4 | `&6抜刀の間合い` | `SHEARS` | status、notable、strength |
| NW W3_3 | 3958 | CRITICAL_DAMAGE +1、CRITICAL_RATE +1.1 | `&6峰返しの極意` | `BOOK` | status、notable、strength |
| NW W4_3 | 3967 | ACCURACY +0.5、MELEE_DEFENSE_PENETRATION_RATE +0.4 | `&6半身の狙い` | `TARGET` | status、notable、strength |
| NW W5_3 | 3976 | MP_REGEN +1.3、SKILL_DAMAGE_INCREASE +1 | `&6澄んだ剣気` | `AMETHYST_SHARD` | status、notable、strength |
| NW GL | 3999 | CRITICAL_RATE +0.8、MAX_MANA +9 | `&b白鞘の門` | `BIRCH_FENCE_GATE` | status、gateway、strength |
| NW GH | 4001 | ACCURACY +0.5、MELEE_DEFENSE_PENETRATION_RATE +0.2、STRENGTH +1 | `&b剣匠の門` | `IRON_DOOR` | status、gateway、strength |
| NW K1 | 4003 | DEFENSE -2、MELEE_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +2.1 | `&c鎧裂きの一刀` | `NETHERITE_SWORD` | status、keystone、strength |
| NW K2 | 4005 | CRITICAL_DAMAGE +1.3、CRITICAL_RATE +2.6、MAX_HEALTH -9 | `&c薄刃の境地` | `DIAMOND_SWORD` | status、keystone、strength |
| NE I5 | 4013 | ATTACK_SPEED +2、MAX_ENERGY +3 | `&6抜き足の拍子` | `FEATHER` | status、notable、agility |
| NE I19 | 4027 | AGILITY +1、ENERGY_COST_REDUCTION +0.7 | `&6流転の足取り` | `RABBIT_FOOT` | status、notable、agility |
| NE O7 | 4040 | ENERGY_COST_REDUCTION +0.8、MAX_MANA +9、MP_REGEN +1.5 | `&6息合わせの型` | `HONEY_BOTTLE` | status、notable、agility |
| NE O14 | 4047 | ATTACK_SPEED +2、MAX_ENERGY +3 | `&6燕返しの歩幅` | `FEATHER` | status、notable、agility |
| NE O21 | 4054 | ENERGY_COST_REDUCTION +0.7、HP_REGEN +0.7、MAX_HEALTH +6 | `&6舞納めの余力` | `HONEYCOMB` | status、notable、agility |
| NE W1_3 | 4065 | ENERGY_COST_REDUCTION +0.7、ENERGY_REGEN +1 | `&6連刃の呼吸` | `BAMBOO` | status、notable、agility |
| NE W2_3 | 4074 | ATTACK_SPEED +2、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6回旋の軸` | `STONECUTTER` | status、notable、agility |
| NE W3_3 | 4083 | ATTACK_SPEED +2、SKILL_DAMAGE_INCREASE +0.5 | `&6追撃の刻み` | `CLOCK` | status、notable、agility |
| NE W4_3 | 4092 | ACCURACY +0.5、ATTACK_SPEED +2 | `&6飛燕の踵` | `LEATHER_BOOTS` | status、notable、agility |
| NE W5_3 | 4101 | ATTACK_SPEED +2、NORMAL_ATTACK_DAMAGE_INCREASE +0.6 | `&6双刃の節回し` | `SHEARS` | status、notable、agility |
| NE GL | 4124 | ATTACK_SPEED +2、ENERGY_REGEN +1 | `&b旋刃の門` | `OAK_FENCE_GATE` | status、gateway、agility |
| NE GH | 4126 | ENERGY_COST_REDUCTION +0.7、MAX_ENERGY +3 | `&b風切の門` | `IRON_DOOR` | status、gateway、agility |
| NE K1 | 4128 | ATTACK_SPEED +3、DEFENSE -2、SKILL_DAMAGE_INCREASE +1.4 | `&c刃踊りの熱狂` | `BLAZE_POWDER` | status、keystone、agility |
| NE K2 | 4130 | ENERGY_COST_REDUCTION +1.7、MAX_HEALTH -11、NORMAL_ATTACK_DAMAGE_INCREASE +1.1 | `&c絶えぬ太刀風` | `WIND_CHARGE` | status、keystone、agility |
| SW I5 | 4138 | ACCURACY +0.7、LIGHTNING_DAMAGE_INCREASE +0.8 | `&6雷紋の鍔` | `LIGHTNING_ROD` | status、notable、element |
| SW I19 | 4152 | ICE_DAMAGE_INCREASE +0.8、MAX_MANA +5 | `&6氷輪の鍔` | `BLUE_ICE` | status、notable、element |
| SW O7 | 4165 | HP_REGEN +0.7、ICE_DAMAGE_INCREASE +0.7、MAX_HEALTH +6 | `&6凍てつく柄巻` | `PACKED_ICE` | status、notable、element |
| SW O14 | 4172 | ACCURACY +0.6、FIRE_DAMAGE_INCREASE +0.9 | `&6紅玉の目釘` | `REDSTONE` | status、notable、element |
| SW O21 | 4179 | FIRE_DAMAGE_INCREASE +0.4、ICE_DAMAGE_INCREASE +0.4、LIGHTNING_DAMAGE_INCREASE +0.4 | `&6三彩の研磨台` | `GRINDSTONE` | status、notable、element |
| SW W1_3 | 4190 | FIRE_DAMAGE_INCREASE +0.7、MAX_ENERGY +3 | `&6火打ちの鍔` | `FLINT_AND_STEEL` | status、notable、element |
| SW W2_3 | 4199 | ICE_DAMAGE_INCREASE +0.7、SKILL_DAMAGE_INCREASE +0.5 | `&6霜晶の刃文` | `PRISMARINE_SHARD` | status、notable、element |
| SW W3_3 | 4208 | LIGHTNING_DAMAGE_INCREASE +0.8、MP_REGEN +1.3 | `&6稲妻の刃文` | `COPPER_INGOT` | status、notable、element |
| SW W4_3 | 4217 | FIRE_DAMAGE_INCREASE +0.7、SKILL_DAMAGE_INCREASE +0.5 | `&6焔の刃文` | `BLAZE_ROD` | status、notable、element |
| SW W5_3 | 4226 | LIGHTNING_DAMAGE_INCREASE +0.6、MAX_MANA +5 | `&6帯電の白鞘` | `QUARTZ` | status、notable、element |
| SW GL | 4249 | LIGHTNING_DAMAGE_INCREASE +0.9、MAX_MANA +5 | `&b雷華の門` | `WARPED_FENCE_GATE` | status、gateway、element |
| SW GH | 4251 | FIRE_DAMAGE_INCREASE +0.5、ICE_DAMAGE_INCREASE +0.5 | `&b霜焔の門` | `CRIMSON_FENCE_GATE` | status、gateway、element |
| SW K1 | 4253 | FIRE_DAMAGE_INCREASE +1.4、LIGHTNING_DAMAGE_INCREASE +1.2、MAX_ENERGY -7 | `&c焼き入れの代償` | `MAGMA_CREAM` | status、keystone、element |
| SW K2 | 4255 | DEFENSE -2、ICE_DAMAGE_INCREASE +1.5、SKILL_DAMAGE_INCREASE +1.2 | `&c砕氷の焼き戻し` | `BLUE_ICE` | status、keystone、element |
| SE I5 | 4263 | ACCURACY +0.7、EVASION +0.4 | `&6反撃の読み` | `SPYGLASS` | status、notable、defense |
| SE I19 | 4277 | EVASION +0.3、MELEE_DEFENSE +1 | `&6鏡面の構え` | `TINTED_GLASS` | status、notable、defense |
| SE O7 | 4290 | COOLDOWN_REDUCTION +0.2、MELEE_DEFENSE +1 | `&6受け太刀の肘` | `IRON_INGOT` | status、notable、defense |
| SE O14 | 4297 | EVASION +0.3、MAX_ENERGY +5 | `&6継ぎ足の間` | `LEATHER_BOOTS` | status、notable、defense |
| SE O21 | 4304 | HEALING_INCREASE +0.9、MAX_HEALTH +6 | `&6傷を閉じる息` | `GLOW_BERRIES` | status、notable、defense |
| SE W1_3 | 4315 | COOLDOWN_REDUCTION +0.3、HP_REGEN +0.5 | `&6息を潜める身法` | `FEATHER` | status、notable、defense |
| SE W2_3 | 4324 | HEALING_INCREASE +0.7、MP_REGEN +1.3 | `&6水面の間合い` | `WATER_BUCKET` | status、notable、defense |
| SE W3_3 | 4333 | DEFENSE +1、EVASION +0.4 | `&6逸らしの小手` | `CHAINMAIL_CHESTPLATE` | status、notable、defense |
| SE W4_3 | 4342 | ENERGY_REGEN +1、HEALING_INCREASE +0.7 | `&6止水の呼吸` | `LILY_PAD` | status、notable、defense |
| SE W5_3 | 4351 | ACCURACY +0.6、EVASION +0.4 | `&6剣先の予兆` | `ENDER_EYE` | status、notable、defense |
| SE GL | 4374 | EVASION +0.3、MAX_MANA +9 | `&b鏡湖の門` | `BIRCH_FENCE_GATE` | status、gateway、defense |
| SE GH | 4376 | ACCURACY +0.6、HEALING_INCREASE +0.7 | `&b燕影の門` | `IRON_DOOR` | status、gateway、defense |
| SE K1 | 4378 | COOLDOWN_REDUCTION +0.6、EVASION +1.1、STRENGTH -1 | `&c空蝉の受け流し` | `PHANTOM_MEMBRANE` | status、keystone、defense |
| SE K2 | 4380 | ATTACK_SPEED -3、HEALING_INCREASE +1.3、HP_REGEN +0.9 | `&c鞘中の静心` | `HEART_OF_THE_SEA` | status、keystone、defense |

### シャープシューターの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 4388 | ACCURACY +1.5、CRITICAL_RATE +1、HP_REGEN +0.7 | `&6遠眼の照星` | `SPYGLASS` | status、notable、agility |
| NW I19 | 4402 | DEXTERITY +1、MP_REGEN +1.5、RANGED_DEFENSE_PENETRATION_RATE +0.3 | `&6風読みの矢羽` | `SPECTRAL_ARROW` | status、notable、accuracy |
| NW O7 | 4415 | ACCURACY +1.1、MAX_ENERGY +3 | `&6静射の支点` | `SPYGLASS` | status、notable、agility |
| NW O14 | 4422 | LIGHTNING_DAMAGE_INCREASE +1、LIGHTNING_PENETRATION +0.3 | `&6雲間の雷光` | `LIGHTNING_ROD` | status、notable、lightning |
| NW O21 | 4429 | ACCURACY +0.7、SUPER_CRITICAL_RATE +0.2 | `&6地平の照準` | `SPYGLASS` | status、notable、agility |
| NW W1_3 | 4440 | LIGHTNING_DAMAGE_INCREASE +0.8、LIGHTNING_PENETRATION +0.4 | `&6雷管の鏃` | `COPPER_INGOT` | status、notable、lightning |
| NW W2_3 | 4449 | ACCURACY +1、CRITICAL_RATE +1.2 | `&6鷹目の照尺` | `QUARTZ` | status、notable、offense |
| NW W3_3 | 4458 | CRITICAL_DAMAGE +1.5、LIGHTNING_DAMAGE_INCREASE +0.6 | `&6遠鳴りの弦` | `FLINT` | status、notable、offense |
| NW W4_3 | 4467 | RANGED_ATTACK +1、RANGED_DEFENSE_PENETRATION_RATE +0.3 | `&6鉄環の的` | `SPECTRAL_ARROW` | status、notable、accuracy |
| NW W5_3 | 4476 | CRITICAL_RATE +0.7、SUPER_CRITICAL_RATE +0.3 | `&6星見の照門` | `AMETHYST_SHARD` | status、notable、astral |
| NW GL | 4499 | ACCURACY +0.9、MAX_MANA +7 | `&b鷹眼の門` | `SPRUCE_FENCE_GATE` | status、gateway、agility |
| NW GH | 4501 | LIGHTNING_DAMAGE_INCREASE +0.6、LIGHTNING_PENETRATION +0.4 | `&b遠雷の門` | `SPRUCE_FENCE_GATE` | status、gateway、lightning |
| NW K1 | 4503 | CRITICAL_DAMAGE +1.8、MAX_HEALTH -8、SUPER_CRITICAL_RATE +0.6 | `&c天頂を射る誓い` | `NETHER_STAR` | status、keystone、astral |
| NW K2 | 4505 | CRITICAL_RATE +1.8、DEFENSE -2、RANGED_DEFENSE_PENETRATION_RATE +0.5 | `&c遠矢の賭け` | `NETHER_STAR` | status、keystone、accuracy |
| NE I5 | 4513 | ATTACK_SPEED +2、HP_REGEN +0.7、MAX_ENERGY +3 | `&6早番えの指` | `FEATHER` | status、notable、agility |
| NE I19 | 4527 | LIGHTNING_DAMAGE_INCREASE +0.5、MP_REGEN +1.5、SHOCKED_APPLY_CHANCE +0.2 | `&6静電の弦` | `LIGHTNING_ROD` | status、notable、shocked |
| NE O7 | 4540 | AGILITY +1、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6刻み引きの輪` | `STONE_SWORD` | status、notable、strength |
| NE O14 | 4547 | ATTACK_SPEED +2、LIGHTNING_DAMAGE_INCREASE +0.5 | `&6銅線の弓身` | `LIGHTNING_ROD` | status、notable、lightning |
| NE O21 | 4554 | ACCURACY +0.5、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6返し矢の調子` | `STONE_SWORD` | status、notable、strength |
| NE W1_3 | 4565 | NORMAL_ATTACK_DAMAGE_INCREASE +0.5、RANGED_ATTACK +1 | `&6二の矢の筈` | `STONE_SWORD` | status、notable、strength |
| NE W2_3 | 4574 | ENERGY_COST_REDUCTION +0.5、MAX_ENERGY +3 | `&6渦巻く矢束` | `HONEY_BOTTLE` | status、notable、energy |
| NE W3_3 | 4583 | ATTACK_SPEED +2、NORMAL_ATTACK_DAMAGE_INCREASE +0.6 | `&6踏み継ぐ拍子` | `FEATHER` | status、notable、agility |
| NE W4_3 | 4592 | ACCURACY +0.7、SHOCKED_APPLY_CHANCE +0.2 | `&6電弧の矢羽` | `LIGHTNING_ROD` | status、notable、shocked |
| NE W5_3 | 4601 | ENERGY_COST_REDUCTION +0.6、ENERGY_REGEN +1 | `&6息継ぎの矢筒` | `BAMBOO` | status、notable、energy |
| NE GL | 4624 | ATTACK_SPEED +2、MAX_ENERGY +4 | `&b速弦の門` | `SPRUCE_FENCE_GATE` | status、gateway、agility |
| NE GH | 4626 | ENERGY_COST_REDUCTION +0.7、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&b疾箭の門` | `SPRUCE_FENCE_GATE` | status、gateway、energy |
| NE K1 | 4628 | ATTACK_SPEED +3、DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1 | `&c百射の代価` | `NETHER_STAR` | status、keystone、agility |
| NE K2 | 4630 | ENERGY_COST_REDUCTION +1.7、MAX_HEALTH -6、SHOCKED_APPLY_CHANCE +0.3 | `&c雷走の鼓動` | `NETHER_STAR` | status、keystone、energy |
| SW I5 | 4638 | FIRE_DAMAGE_INCREASE +0.5、FIRE_PENETRATION +0.1、HP_REGEN +0.7 | `&6赤熱の矢筈` | `CHARCOAL` | status、notable、fire |
| SW I19 | 4652 | ICE_DAMAGE_INCREASE +0.5、ICE_PENETRATION +0.1 | `&6霜紋の矢筈` | `ICE` | status、notable、ice |
| SW O7 | 4665 | FIRE_DAMAGE_INCREASE +0.5、MAX_MANA +5、MP_REGEN +1.5 | `&6焼成の刻印` | `CHARCOAL` | status、notable、fire |
| SW O14 | 4672 | ACCURACY +0.8、ICE_DAMAGE_INCREASE +0.5 | `&6雪華の刻印` | `ICE` | status、notable、ice |
| SW O21 | 4679 | FIRE_DAMAGE_INCREASE +0.2、ICE_DAMAGE_INCREASE +0.2 | `&6相克の弓床` | `CHARCOAL` | status、notable、fire |
| SW W1_3 | 4690 | FIRE_PENETRATION +0.1、RANGED_ATTACK +1 | `&6炭火の矢尻` | `BLAZE_POWDER` | status、notable、fire |
| SW W2_3 | 4699 | ICE_PENETRATION +0.1、MAX_MANA +5 | `&6氷柱の研石` | `PRISMARINE_SHARD` | status、notable、ice |
| SW W3_3 | 4708 | FIRE_DAMAGE_INCREASE +0.3、SKILL_DAMAGE_INCREASE +0.7 | `&6燐光の矢羽` | `CHARCOAL` | status、notable、fire |
| SW W4_3 | 4717 | ICE_DAMAGE_INCREASE +0.3、MANA_COST_REDUCTION +0.3 | `&6霜露の弓弦` | `ICE` | status、notable、ice |
| SW W5_3 | 4726 | MAX_ENERGY +4、SKILL_DAMAGE_INCREASE +0.7 | `&6二色の矢立` | `BOOK` | status、notable、astral |
| SW GL | 4749 | FIRE_DAMAGE_INCREASE +0.2、FIRE_PENETRATION +0.1 | `&b緋箭の門` | `SPRUCE_FENCE_GATE` | status、gateway、fire |
| SW GH | 4751 | ICE_DAMAGE_INCREASE +0.2、ICE_PENETRATION +0.1 | `&b氷箭の門` | `SPRUCE_FENCE_GATE` | status、gateway、ice |
| SW K1 | 4753 | DEFENSE -2、FIRE_DAMAGE_INCREASE +0.8、FIRE_PENETRATION +0.3 | `&c陽炎の弦契` | `NETHER_STAR` | status、keystone、fire |
| SW K2 | 4755 | ICE_DAMAGE_INCREASE +0.8、ICE_PENETRATION +0.3、MAX_HEALTH -7 | `&c氷鏡の弦契` | `NETHER_STAR` | status、keystone、ice |
| SE I5 | 4763 | ACCURACY +1、MP_REGEN +1.5、RANGED_ATTACK +1 | `&6狩場の歩測` | `SPYGLASS` | status、notable、agility |
| SE I19 | 4777 | HEALING_INCREASE +0.8、MAX_ENERGY +3 | `&6救いの矢筒` | `GHAST_TEAR` | status、notable、health |
| SE O7 | 4790 | MAX_ENERGY +3、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6的場の心得` | `STONE_SWORD` | status、notable、strength |
| SE O14 | 4797 | HP_REGEN +0.6、MAX_HEALTH +7 | `&6野営の包帯` | `GLOW_BERRIES` | status、notable、health |
| SE O21 | 4804 | ACCURACY +0.9、RANGED_ATTACK +1 | `&6藪越しの射線` | `BOW` | status、notable、wind |
| SE W1_3 | 4815 | AGILITY +1、EVASION +0.6 | `&6獣道の足運び` | `FERN` | status、notable、wind |
| SE W2_3 | 4824 | DEXTERITY +1、RANGED_ATTACK +1 | `&6弓手の革手袋` | `BOW` | status、notable、wind |
| SE W3_3 | 4833 | ACCURACY +0.7、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6追い矢の姿勢` | `STONE_SWORD` | status、notable、strength |
| SE W4_3 | 4842 | HEALING_INCREASE +0.6、HP_REGEN +0.6 | `&6木陰の手当` | `GHAST_TEAR` | status、notable、health |
| SE W5_3 | 4851 | EVASION +0.3、MOVEMENT_SPEED +2 | `&6羽根の踏み台` | `SUGAR` | status、notable、wind |
| SE GL | 4874 | ACCURACY +0.7、HP_REGEN +0.5 | `&b狩庭の門` | `SPRUCE_FENCE_GATE` | status、gateway、agility |
| SE GH | 4876 | HEALING_INCREASE +0.7、MAX_HEALTH +7 | `&b野営の門` | `SPRUCE_FENCE_GATE` | status、gateway、health |
| SE K1 | 4878 | DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1.6、RANGED_ATTACK +2 | `&c狩人の一張り` | `NETHER_STAR` | status、keystone、wind |
| SE K2 | 4880 | CRITICAL_RATE -1、HEALING_INCREASE +1.6、MOVEMENT_SPEED +2 | `&c救命の矢文` | `NETHER_STAR` | status、keystone、health |

### ファントムアーチャーの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 4888 | HP_REGEN +0.7、SKILL_DAMAGE_INCREASE +0.5、WEAKNESS_APPLY_CHANCE +0.2 | `&6影糸の初針` | `COBWEB` | status、notable、weakness |
| NW I19 | 4902 | ACCURACY +0.7、BLINDNESS_APPLY_CHANCE +0.2、MP_REGEN +1.6 | `&6闇花の萼` | `INK_SAC` | status、notable、blindness |
| NW O7 | 4915 | DEXTERITY +1、SKILL_DAMAGE_INCREASE +0.5 | `&6魂追いの緒` | `BOOK` | status、notable、astral |
| NW O14 | 4922 | BLINDNESS_APPLY_CHANCE +0.1、CONDITION_DURATION_INCREASE +0.2 | `&6暗幕の縫目` | `ECHO_SHARD` | status、notable、condition |
| NW O21 | 4929 | CRITICAL_RATE +1.2、RANGED_DEFENSE_PENETRATION_RATE +0.2 | `&6日蝕の照星` | `QUARTZ` | status、notable、offense |
| NW W1_3 | 4940 | CONDITION_DURATION_INCREASE +0.2、WEAKNESS_APPLY_CHANCE +0.1 | `&6縫い留める影` | `ECHO_SHARD` | status、notable、condition |
| NW W2_3 | 4949 | CRITICAL_RATE +0.7、RANGED_DEFENSE_PENETRATION_RATE +0.3 | `&6墨染の矢先` | `SPECTRAL_ARROW` | status、notable、accuracy |
| NW W3_3 | 4958 | CONDITION_DURATION_INCREASE +0.2、SKILL_DAMAGE_INCREASE +0.7 | `&6霊脈の継ぎ目` | `BOOK` | status、notable、astral |
| NW W4_3 | 4967 | RANGED_ATTACK +1、RANGED_DEFENSE_PENETRATION_RATE +0.4 | `&6影抜きの鏃` | `SPECTRAL_ARROW` | status、notable、accuracy |
| NW W5_3 | 4976 | BLINDNESS_APPLY_CHANCE +0.2、CRITICAL_RATE +0.7 | `&6黒絹の眼帯` | `INK_SAC` | status、notable、blindness |
| NW GL | 4999 | MAX_MANA +6、WEAKNESS_APPLY_CHANCE +0.1 | `&b影針の門` | `SPRUCE_FENCE_GATE` | status、gateway、weakness |
| NW GH | 5001 | BLINDNESS_APPLY_CHANCE +0.1、CONDITION_DURATION_INCREASE +0.1、MAX_MANA +5 | `&b幽弦の門` | `SPRUCE_FENCE_GATE` | status、gateway、blindness |
| NW K1 | 5003 | MAX_HEALTH -7、SKILL_DAMAGE_INCREASE +1.1、WEAKNESS_APPLY_CHANCE +0.4 | `&c黒糸の契り` | `NETHER_STAR` | status、keystone、weakness |
| NW K2 | 5005 | CRITICAL_RATE +1.8、DEFENSE -2、RANGED_DEFENSE_PENETRATION_RATE +0.4 | `&c欠月の射法` | `NETHER_STAR` | status、keystone、accuracy |
| NE I5 | 5013 | EVASION +0.3、HP_REGEN +0.7、MOVEMENT_SPEED +2 | `&6霧際の一歩` | `SUGAR` | status、notable、wind |
| NE I19 | 5027 | EVASION +0.5、MAX_ENERGY +3 | `&6空蹴りの踵` | `FERN` | status、notable、wind |
| NE O7 | 5040 | ACCURACY +0.8、MOVEMENT_SPEED +1 | `&6風向きの読み` | `SPYGLASS` | status、notable、agility |
| NE O14 | 5047 | ENERGY_COST_REDUCTION +0.7、MAX_ENERGY +4 | `&6沈み込む膝` | `HONEY_BOTTLE` | status、notable、energy |
| NE O21 | 5054 | COOLDOWN_REDUCTION +0.3、RANGED_ATTACK +1 | `&6返し足の間` | `CLOCK` | status、notable、resource |
| NE W1_3 | 5065 | AGILITY +1、ENERGY_COST_REDUCTION +0.6 | `&6霞む足跡` | `HONEY_BOTTLE` | status、notable、energy |
| NE W2_3 | 5074 | ACCURACY +0.5、MOVEMENT_SPEED +1 | `&6滑空の矢羽` | `SUGAR` | status、notable、wind |
| NE W3_3 | 5083 | COOLDOWN_REDUCTION +0.5、ENERGY_COST_REDUCTION +0.5 | `&6風抜けの襟` | `CLOCK` | status、notable、resource |
| NE W4_3 | 5092 | EVASION +0.3、NORMAL_ATTACK_DAMAGE_INCREASE +0.5 | `&6後ろ弓の構え` | `STONE_SWORD` | status、notable、strength |
| NE W5_3 | 5101 | EVASION +0.4、MAX_MANA +8、MP_REGEN +1.6 | `&6置き影の鈴` | `FERN` | status、notable、wind |
| NE GL | 5124 | MAX_ENERGY +5、MOVEMENT_SPEED +1 | `&b薄霧の門` | `SPRUCE_FENCE_GATE` | status、gateway、wind |
| NE GH | 5126 | ENERGY_COST_REDUCTION +0.6、EVASION +0.4 | `&b空路の門` | `SPRUCE_FENCE_GATE` | status、gateway、wind |
| NE K1 | 5128 | DEFENSE -2、EVASION +0.8、MOVEMENT_SPEED +3 | `&c雲渡りの誓い` | `NETHER_STAR` | status、keystone、wind |
| NE K2 | 5130 | ENERGY_COST_REDUCTION +1.4、MAX_HEALTH -7、NORMAL_ATTACK_DAMAGE_INCREASE +0.8 | `&c無影の跳躍` | `NETHER_STAR` | status、keystone、energy |
| SW I5 | 5138 | COOLDOWN_REDUCTION +0.6、HP_REGEN +0.7、SKILL_DAMAGE_INCREASE +0.5 | `&6残響の番え` | `CLOCK` | status、notable、resource |
| SW I19 | 5152 | MANA_COST_REDUCTION +0.5、MAX_ENERGY +3 | `&6幻弓の弦座` | `LAPIS_LAZULI` | status、notable、mana |
| SW O7 | 5165 | MAX_MANA +6、SKILL_DAMAGE_INCREASE +0.5 | `&6反響の矢筒` | `BOOK` | status、notable、astral |
| SW O14 | 5172 | COOLDOWN_REDUCTION +0.4、ENERGY_COST_REDUCTION +0.5 | `&6重なる弦音` | `CLOCK` | status、notable、resource |
| SW O21 | 5179 | ACCURACY +0.8、MANA_COST_REDUCTION +0.4 | `&6幻奏の終止` | `LAPIS_LAZULI` | status、notable、mana |
| SW W1_3 | 5190 | ENERGY_COST_REDUCTION +0.6、MAX_MANA +6 | `&6写し身の手甲` | `HONEY_BOTTLE` | status、notable、energy |
| SW W2_3 | 5199 | COOLDOWN_REDUCTION +0.4、MP_REGEN +1.8 | `&6迷音の調律` | `CLOCK` | status、notable、resource |
| SW W3_3 | 5208 | DEXTERITY +1、SKILL_DAMAGE_INCREASE +0.6 | `&6霊射の間奏` | `BOOK` | status、notable、astral |
| SW W4_3 | 5217 | MANA_COST_REDUCTION +0.5、SKILL_DAMAGE_INCREASE +0.5 | `&6二重の弓影` | `LAPIS_LAZULI` | status、notable、mana |
| SW W5_3 | 5226 | ENERGY_COST_REDUCTION +0.6、ENERGY_REGEN +1 | `&6絶えぬ残響` | `HONEY_BOTTLE` | status、notable、energy |
| SW GL | 5249 | COOLDOWN_REDUCTION +0.3、MAX_ENERGY +4 | `&b反響の門` | `SPRUCE_FENCE_GATE` | status、gateway、resource |
| SW GH | 5251 | MANA_COST_REDUCTION +0.3、SKILL_DAMAGE_INCREASE +0.5 | `&b幻奏の門` | `SPRUCE_FENCE_GATE` | status、gateway、astral |
| SW K1 | 5253 | COOLDOWN_REDUCTION +1.1、DEFENSE -2、SKILL_DAMAGE_INCREASE +1 | `&c無窮の輪唱` | `NETHER_STAR` | status、keystone、resource |
| SW K2 | 5255 | ENERGY_COST_REDUCTION +1.5、MANA_COST_REDUCTION +0.9、MAX_HEALTH -8 | `&c幻身の弦契` | `NETHER_STAR` | status、keystone、mana |
| SE I5 | 5263 | ACCURACY +1.1、RANGED_ATTACK +1 | `&6宵待ちの弓` | `BOW` | status、notable、wind |
| SE I19 | 5277 | HEALING_INCREASE +0.8、MAX_HEALTH +8 | `&6夜営の薬筒` | `GHAST_TEAR` | status、notable、health |
| SE O7 | 5290 | HP_REGEN +0.7、MAX_ENERGY +4 | `&6夜番の焚火` | `GLOW_BERRIES` | status、notable、health |
| SE O14 | 5297 | ACCURACY +0.7、HEALING_INCREASE +0.7 | `&6見張りの合図` | `SPYGLASS` | status、notable、agility |
| SE O21 | 5304 | DEXTERITY +1、RANGED_ATTACK +1 | `&6静夜の射場` | `BOW` | status、notable、wind |
| SE W1_3 | 5315 | AGILITY +1、MAX_ENERGY +3、NORMAL_ATTACK_DAMAGE_INCREASE +0.6 | `&6無音の矢羽` | `STONE_SWORD` | status、notable、strength |
| SE W2_3 | 5324 | NORMAL_ATTACK_DAMAGE_INCREASE +0.5、RANGED_ATTACK +1 | `&6宵空の矢雨` | `BOW` | status、notable、wind |
| SE W3_3 | 5333 | ACCURACY +0.6、EVASION +0.4 | `&6伏射の腕当` | `FERN` | status、notable、wind |
| SE W4_3 | 5342 | MAX_MANA +7、MP_REGEN +1.6、NORMAL_ATTACK_DAMAGE_INCREASE +0.6 | `&6星影の待伏せ` | `STONE_SWORD` | status、notable、strength |
| SE W5_3 | 5351 | ACCURACY +0.5、ENERGY_REGEN +1 | `&6遊撃の矢籠` | `BAMBOO` | status、notable、energy |
| SE GL | 5374 | ACCURACY +0.6、MAX_ENERGY +4 | `&b宵弓の門` | `SPRUCE_FENCE_GATE` | status、gateway、agility |
| SE GH | 5376 | HEALING_INCREASE +0.5、HP_REGEN +0.7 | `&b夜警の門` | `SPRUCE_FENCE_GATE` | status、gateway、health |
| SE K1 | 5378 | EVASION -0.8、NORMAL_ATTACK_DAMAGE_INCREASE +1.4、RANGED_ATTACK +2 | `&c群影の狩猟` | `NETHER_STAR` | status、keystone、strength |
| SE K2 | 5380 | EVASION +0.6、HEALING_INCREASE +1.4、SKILL_DAMAGE_INCREASE -0.8 | `&c宵守の備え` | `NETHER_STAR` | status、keystone、health |

### ウィザードの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 5388 | CAST_TIME_REDUCTION +0.5、HP_REGEN +0.7、MAGIC_ATTACK +1 | `&6導晶の焦点` | `BLAZE_ROD` | status、notable、astral |
| NW I19 | 5402 | MAGIC_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +0.5 | `&6結晶弾の稜` | `AMETHYST_SHARD` | status、notable、intelligence |
| NW O7 | 5415 | ACCURACY +0.6、SKILL_DAMAGE_INCREASE +0.6 | `&6導光の杖座` | `BOOK` | status、notable、astral |
| NW O14 | 5422 | MANA_COST_REDUCTION +0.4、MP_REGEN +1.1 | `&6微光の魔墨` | `PRISMARINE_CRYSTALS` | status、notable、azure |
| NW O21 | 5429 | MAGIC_ATTACK +1、MAX_MANA +5 | `&6射出の焦距` | `BLAZE_ROD` | status、notable、astral |
| NW W1_3 | 5440 | CAST_TIME_REDUCTION +0.6、MP_REGEN +1 | `&6魔導師の筆先` | `WRITABLE_BOOK` | status、notable、mana |
| NW W2_3 | 5449 | MAX_MANA +5、SKILL_DAMAGE_INCREASE +0.6 | `&6複屈折の珠` | `BOOK` | status、notable、astral |
| NW W3_3 | 5458 | INTELLIGENCE +1、MAGIC_ATTACK +1 | `&6青硝子の杖環` | `BLAZE_ROD` | status、notable、astral |
| NW W4_3 | 5467 | ACCURACY +0.5、MANA_COST_REDUCTION +0.6 | `&6波紋の読法` | `LAPIS_LAZULI` | status、notable、mana |
| NW W5_3 | 5476 | CAST_TIME_REDUCTION +0.4、MAGIC_DEFENSE_PENETRATION_RATE +0.3 | `&6透晶の印面` | `AMETHYST_SHARD` | status、notable、intelligence |
| NW GL | 5499 | CAST_TIME_REDUCTION +0.3、MAX_MANA +5 | `&b導光の門` | `WARPED_FENCE_GATE` | status、gateway、mana |
| NW GH | 5501 | MAGIC_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +0.5 | `&b晶窓の門` | `WARPED_FENCE_GATE` | status、gateway、intelligence |
| NW K1 | 5503 | MAGIC_DEFENSE_PENETRATION_RATE +0.5、MAX_HEALTH -6、SKILL_DAMAGE_INCREASE +1.2 | `&c無垢の屈折` | `NETHER_STAR` | status、keystone、intelligence |
| NW K2 | 5505 | CAST_TIME_REDUCTION +1.2、DEFENSE -2、MAGIC_ATTACK +2 | `&c底なしの硯` | `NETHER_STAR` | status、keystone、mana |
| NE I5 | 5513 | FIRE_DAMAGE_INCREASE +0.8、FIRE_PENETRATION +0.2、HP_REGEN +0.7 | `&6炉心の三角晶` | `CHARCOAL` | status、notable、fire |
| NE I19 | 5527 | ICE_DAMAGE_INCREASE +0.8、ICE_PENETRATION +0.2 | `&6霜花の三角晶` | `ICE` | status、notable、ice |
| NE O7 | 5540 | FIRE_DAMAGE_INCREASE +0.7、SKILL_DAMAGE_INCREASE +0.9 | `&6熱線の焦面` | `CHARCOAL` | status、notable、fire |
| NE O14 | 5547 | ICE_DAMAGE_INCREASE +0.7、MP_REGEN +1.8 | `&6氷線の焦面` | `ICE` | status、notable、ice |
| NE O21 | 5554 | CAST_TIME_REDUCTION +0.4、LIGHTNING_DAMAGE_INCREASE +0.7 | `&6雷線の焦面` | `LIGHTNING_ROD` | status、notable、lightning |
| NE W1_3 | 5565 | LIGHTNING_DAMAGE_INCREASE +0.8、LIGHTNING_PENETRATION +0.2 | `&6放電の三角晶` | `LIGHTNING_ROD` | status、notable、lightning |
| NE W2_3 | 5574 | FIRE_PENETRATION +0.2、MAX_MANA +8 | `&6赤熱の分光器` | `BLAZE_POWDER` | status、notable、fire |
| NE W3_3 | 5583 | ICE_PENETRATION +0.2、MAX_ENERGY +3 | `&6凍雲の分光器` | `PRISMARINE_SHARD` | status、notable、ice |
| NE W4_3 | 5592 | ACCURACY +0.8、LIGHTNING_PENETRATION +0.2 | `&6青雷の分光器` | `COPPER_INGOT` | status、notable、lightning |
| NE W5_3 | 5601 | FIRE_DAMAGE_INCREASE +0.3、ICE_DAMAGE_INCREASE +0.3、LIGHTNING_DAMAGE_INCREASE +0.3 | `&6三稜の集束環` | `CHARCOAL` | status、notable、fire |
| NE GL | 5624 | FIRE_DAMAGE_INCREASE +0.2、ICE_DAMAGE_INCREASE +0.2、LIGHTNING_DAMAGE_INCREASE +0.2 | `&b三光の門` | `WARPED_FENCE_GATE` | status、gateway、fire |
| NE GH | 5626 | FIRE_PENETRATION +0.1、ICE_PENETRATION +0.1、LIGHTNING_PENETRATION +0.1 | `&b三稜の門` | `WARPED_FENCE_GATE` | status、gateway、fire |
| NE K1 | 5628 | DEFENSE -2、FIRE_DAMAGE_INCREASE +0.9、ICE_DAMAGE_INCREASE +0.9、LIGHTNING_DAMAGE_INCREASE +0.9 | `&c三相の共振` | `NETHER_STAR` | status、keystone、fire |
| NE K2 | 5630 | FIRE_PENETRATION +0.2、ICE_PENETRATION +0.2、LIGHTNING_PENETRATION +0.2、MAX_HEALTH -7 | `&c三稜の逆光` | `NETHER_STAR` | status、keystone、fire |
| SW I5 | 5638 | CAST_TIME_REDUCTION +0.6、HP_REGEN +0.7、SKILL_DAMAGE_INCREASE +0.7 | `&6重詠の初句` | `BOOK` | status、notable、astral |
| SW I19 | 5652 | MAGIC_ATTACK +1、MAGIC_DEFENSE_PENETRATION_RATE +0.3 | `&6螺旋の杖芯` | `AMETHYST_SHARD` | status、notable、intelligence |
| SW O7 | 5665 | MAX_MANA +9、MP_REGEN +1.8 | `&6魔力溜めの器` | `AMETHYST_SHARD` | status、notable、azure |
| SW O14 | 5672 | CAST_TIME_REDUCTION +0.5、SKILL_DAMAGE_INCREASE +0.5 | `&6深層の余白` | `WRITABLE_BOOK` | status、notable、mana |
| SW O21 | 5679 | MAGIC_ATTACK +1、MAX_MANA +8 | `&6結句の魔環` | `BLAZE_ROD` | status、notable、astral |
| SW W1_3 | 5690 | MAX_MANA +7、SKILL_DAMAGE_INCREASE +0.5 | `&6星墨の写本` | `AMETHYST_SHARD` | status、notable、azure |
| SW W2_3 | 5699 | CAST_TIME_REDUCTION +0.7、MANA_COST_REDUCTION +0.4 | `&6詠唱の句点` | `WRITABLE_BOOK` | status、notable、mana |
| SW W3_3 | 5708 | ACCURACY +0.8、MAGIC_DEFENSE_PENETRATION_RATE +0.4 | `&6魔槍の照準` | `AMETHYST_SHARD` | status、notable、intelligence |
| SW W4_3 | 5717 | INTELLIGENCE +1、MAGIC_ATTACK +1 | `&6重層の頁` | `BLAZE_ROD` | status、notable、astral |
| SW W5_3 | 5726 | MAX_MANA +6、SKILL_DAMAGE_INCREASE +0.8 | `&6交差する光条` | `BOOK` | status、notable、astral |
| SW GL | 5749 | CAST_TIME_REDUCTION +0.4、MAX_MANA +7 | `&b重詠の門` | `WARPED_FENCE_GATE` | status、gateway、azure |
| SW GH | 5751 | MAGIC_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +0.6 | `&b魔槍の門` | `WARPED_FENCE_GATE` | status、gateway、intelligence |
| SW K1 | 5753 | CAST_TIME_REDUCTION +1、MAX_HEALTH -9、MAX_MANA +15 | `&c双声の詠唱` | `NETHER_STAR` | status、keystone、mana |
| SW K2 | 5755 | DEFENSE -2、MAGIC_DEFENSE_PENETRATION_RATE +0.5、SKILL_DAMAGE_INCREASE +1.6 | `&c深奥の放出` | `NETHER_STAR` | status、keystone、astral |
| SE I5 | 5763 | ACCURACY +0.8、HEALING_INCREASE +0.8、MAX_HEALTH +5、MP_REGEN +1 | `&6結晶の手当` | `GHAST_TEAR` | status、notable、health |
| SE I19 | 5777 | MANA_COST_REDUCTION +0.5、MAX_MANA +5 | `&6還流の泉脈` | `LAPIS_LAZULI` | status、notable、mana |
| SE O7 | 5790 | BUFF_DURATION_INCREASE +1、MAX_HEALTH +5 | `&6滴る晶鐘` | `GLOWSTONE_DUST` | status、notable、light |
| SE O14 | 5797 | CAST_TIME_REDUCTION +0.4、HEALING_INCREASE +0.5 | `&6結び直す術糸` | `WRITABLE_BOOK` | status、notable、mana |
| SE O21 | 5804 | HEALING_INCREASE +0.6、MAX_MANA +5 | `&6静養の敷布` | `GHAST_TEAR` | status、notable、health |
| SE W1_3 | 5815 | HEALING_INCREASE +0.5、HP_REGEN +0.5 | `&6青露の小瓶` | `GLOW_BERRIES` | status、notable、health |
| SE W2_3 | 5824 | BUFF_DURATION_INCREASE +0.8、CAST_TIME_REDUCTION +0.3 | `&6余韻の詠句` | `GLOWSTONE_DUST` | status、notable、light |
| SE W3_3 | 5833 | MAX_MANA +5、MAX_SHIELD +4 | `&6水晶の薄衣` | `SHIELD` | status、notable、shield |
| SE W4_3 | 5842 | BUFF_DURATION_INCREASE +0.6、MP_REGEN +1 | `&6呼応する水面` | `PRISMARINE_CRYSTALS` | status、notable、azure |
| SE W5_3 | 5851 | HP_REGEN +0.5、MANA_COST_REDUCTION +0.6 | `&6魔素の貯水槽` | `LAPIS_LAZULI` | status、notable、mana |
| SE GL | 5874 | BUFF_DURATION_INCREASE +0.7、HP_REGEN +0.5 | `&b還流の門` | `WARPED_FENCE_GATE` | status、gateway、light |
| SE GH | 5876 | MANA_COST_REDUCTION +0.5、MP_REGEN +1 | `&b晶泉の門` | `WARPED_FENCE_GATE` | status、gateway、mana |
| SE K1 | 5878 | BUFF_DURATION_INCREASE +1.8、HEALING_INCREASE +1.4、MAGIC_ATTACK -1 | `&c還命の誓詞` | `NETHER_STAR` | status、keystone、health |
| SE K2 | 5880 | DEFENSE -2、MANA_COST_REDUCTION +1.1、MP_REGEN +1.1 | `&c尽きぬ湧泉` | `NETHER_STAR` | status、keystone、azure |

### アークメイジの主要・キーストーン・道標

| 位置 | nodeId | 効果（FLAT） | 表示名 | アイコン | タグ |
|---|---|---|---|---|---|
| NW I5 | 5888 | HP_REGEN +0.7、MAGIC_ATTACK +1、NONE_DAMAGE_INCREASE +0.4 | `&6星条の照準` | `QUARTZ` | status、notable、starlight |
| NW I19 | 5902 | ACCURACY +0.5、MAGIC_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +0.5 | `&6星槍の尖端` | `AMETHYST_SHARD` | status、notable、intelligence |
| NW O7 | 5915 | MAGIC_DEFENSE_PENETRATION_RATE +0.3、MAX_ENERGY +4 | `&6重力井の縁` | `AMETHYST_SHARD` | status、notable、intelligence |
| NW O14 | 5922 | ACCURACY +0.5、MAGIC_ATTACK +1 | `&6恒星の焦点` | `BLAZE_ROD` | status、notable、astral |
| NW O21 | 5929 | NONE_DAMAGE_INCREASE +0.4、SKILL_DAMAGE_INCREASE +0.5 | `&6星座の結線` | `QUARTZ` | status、notable、starlight |
| NW W1_3 | 5940 | CAST_TIME_REDUCTION +0.4、MAX_MANA +7、MP_REGEN +1.8 | `&6天球の軸受` | `WRITABLE_BOOK` | status、notable、mana |
| NW W2_3 | 5949 | NONE_DAMAGE_INCREASE +0.3、SKILL_DAMAGE_INCREASE +0.6 | `&6流星の星図` | `BOOK` | status、notable、astral |
| NW W3_3 | 5958 | ACCURACY +0.7、INTELLIGENCE +1 | `&6軌道の計算尺` | `SPYGLASS` | status、notable、agility |
| NW W4_3 | 5967 | MAGIC_DEFENSE_PENETRATION_RATE +0.2、NONE_DAMAGE_INCREASE +0.4 | `&6光条の刻み目` | `QUARTZ` | status、notable、starlight |
| NW W5_3 | 5976 | CAST_TIME_REDUCTION +0.4、SKILL_DAMAGE_INCREASE +0.7 | `&6星弾の射表` | `BOOK` | status、notable、astral |
| NW GL | 5999 | ACCURACY +0.5、NONE_DAMAGE_INCREASE +0.3 | `&b星槍の門` | `WARPED_FENCE_GATE` | status、gateway、starlight |
| NW GH | 6001 | CAST_TIME_REDUCTION +0.5、SKILL_DAMAGE_INCREASE +0.5 | `&b天球の門` | `WARPED_FENCE_GATE` | status、gateway、mana |
| NW K1 | 6003 | MAGIC_ATTACK +2、MAX_HEALTH -8、NONE_DAMAGE_INCREASE +0.6 | `&c天墜の観測` | `NETHER_STAR` | status、keystone、starlight |
| NW K2 | 6005 | DEFENSE -2、MAGIC_DEFENSE_PENETRATION_RATE +0.4、SKILL_DAMAGE_INCREASE +1.2 | `&c星核の放射` | `NETHER_STAR` | status、keystone、intelligence |
| NE I5 | 6013 | CONDITION_DURATION_INCREASE +0.2、COOLDOWN_REDUCTION +0.5、HP_REGEN +0.7 | `&6縛陣の結び目` | `ECHO_SHARD` | status、notable、condition |
| NE I19 | 6027 | COOLDOWN_REDUCTION +0.6、MAX_MANA +7 | `&6静止の円周` | `CLOCK` | status、notable、resource |
| NE O7 | 6040 | MAGIC_DEFENSE_PENETRATION_RATE +0.2、SKILL_DAMAGE_INCREASE +0.5 | `&6折返しの円弧` | `BOOK` | status、notable、astral |
| NE O14 | 6047 | ACCURACY +0.7、MANA_COST_REDUCTION +0.5 | `&6歩幅の観測` | `LAPIS_LAZULI` | status、notable、mana |
| NE O21 | 6054 | COOLDOWN_REDUCTION +0.4、SKILL_DAMAGE_INCREASE +0.5 | `&6退路の封印` | `CLOCK` | status、notable、resource |
| NE W1_3 | 6065 | CONDITION_DURATION_INCREASE +0.1、SKILL_DAMAGE_INCREASE +0.5 | `&6引力の鎖環` | `BOOK` | status、notable、astral |
| NE W2_3 | 6074 | ACCURACY +0.6、COOLDOWN_REDUCTION +0.4 | `&6押し波の刻線` | `CLOCK` | status、notable、resource |
| NE W3_3 | 6083 | MANA_COST_REDUCTION +0.5、MAX_MANA +5 | `&6捕縛の目盛` | `LAPIS_LAZULI` | status、notable、mana |
| NE W4_3 | 6092 | CONDITION_DURATION_INCREASE +0.1、MP_REGEN +1.1 | `&6留め針の陣紋` | `ECHO_SHARD` | status、notable、condition |
| NE W5_3 | 6101 | COOLDOWN_REDUCTION +0.4、MAX_ENERGY +3 | `&6閉環の鍵` | `CLOCK` | status、notable、resource |
| NE GL | 6124 | CONDITION_DURATION_INCREASE +0.1、MAX_MANA +5 | `&b縛鎖の門` | `WARPED_FENCE_GATE` | status、gateway、condition |
| NE GH | 6126 | COOLDOWN_REDUCTION +0.2、MANA_COST_REDUCTION +0.4 | `&b閉環の門` | `WARPED_FENCE_GATE` | status、gateway、resource |
| NE K1 | 6128 | CONDITION_DURATION_INCREASE +0.3、COOLDOWN_REDUCTION +0.9、MAX_HEALTH -8 | `&c時縛の約定` | `NETHER_STAR` | status、keystone、condition |
| NE K2 | 6130 | DEFENSE -2、MANA_COST_REDUCTION +1、SKILL_DAMAGE_INCREASE +1.1 | `&c引力の反転` | `NETHER_STAR` | status、keystone、astral |
| SW I5 | 6138 | ACCURACY +0.8、HEALING_INCREASE +0.6、SUPPORT_POWER +2 | `&6慈星の灯皿` | `BELL` | status、notable、light |
| SW I19 | 6152 | CAST_TIME_REDUCTION +0.3、HEALING_INCREASE +0.8 | `&6澄明の水盤` | `GHAST_TEAR` | status、notable、health |
| SW O7 | 6165 | BUFF_DURATION_INCREASE +1、MAX_MANA +7 | `&6守夜の祈祷` | `GLOWSTONE_DUST` | status、notable、light |
| SW O14 | 6172 | HEALING_INCREASE +0.8、HP_REGEN +0.8 | `&6星辰の薬杯` | `GHAST_TEAR` | status、notable、health |
| SW O21 | 6179 | BUFF_DURATION_INCREASE +0.8、SUPPORT_POWER +1 | `&6巡礼の結び` | `BELL` | status、notable、light |
| SW W1_3 | 6190 | MANA_COST_REDUCTION +0.4、SUPPORT_POWER +1 | `&6施療の陣筆` | `BELL` | status、notable、light |
| SW W2_3 | 6199 | BUFF_DURATION_INCREASE +0.6、HEALING_INCREASE +0.6 | `&6治癒の光輪` | `GHAST_TEAR` | status、notable、health |
| SW W3_3 | 6208 | MAX_ENERGY +3、SUPPORT_POWER +2 | `&6活泉の陣紋` | `BELL` | status、notable、light |
| SW W4_3 | 6217 | BUFF_DURATION_INCREASE +0.9、MP_REGEN +1.4 | `&6香炉の残り火` | `GLOWSTONE_DUST` | status、notable、light |
| SW W5_3 | 6226 | CAST_TIME_REDUCTION +0.4、SUPPORT_POWER +1 | `&6清めの水鏡` | `BELL` | status、notable、light |
| SW GL | 6249 | MP_REGEN +1.3、SUPPORT_POWER +2 | `&b慈雨の門` | `WARPED_FENCE_GATE` | status、gateway、light |
| SW GH | 6251 | BUFF_DURATION_INCREASE +0.6、MANA_COST_REDUCTION +0.5 | `&b泉灯の門` | `WARPED_FENCE_GATE` | status、gateway、light |
| SW K1 | 6253 | HEALING_INCREASE +1.3、MAGIC_ATTACK -2、SUPPORT_POWER +2 | `&c慈雨の奉献` | `NETHER_STAR` | status、keystone、light |
| SW K2 | 6255 | BUFF_DURATION_INCREASE +1.8、HEALING_INCREASE +0.7、MAX_HEALTH -8 | `&c白燈の誓願` | `NETHER_STAR` | status、keystone、light |
| SE I5 | 6263 | ACCURACY +0.8、DAMAGE_REDUCTION_RATE +0.3、MAX_SHIELD +3 | `&6守星の台座` | `SHIELD` | status、notable、shield |
| SE I19 | 6277 | MAX_SHIELD +2、SHIELD_RECHARGE_REDUCTION +0.3 | `&6星盾の継手` | `PRISMARINE_CRYSTALS` | status、notable、shield |
| SE O7 | 6290 | DEFENSE +1、KNOCKBACK_RESISTANCE +1.2 | `&6結界の外縁` | `IRON_BOOTS` | status、notable、durability |
| SE O14 | 6297 | MAX_SHIELD +3、SHIELD_RECHARGE_REDUCTION +0.2 | `&6金環の盾架` | `SHIELD` | status、notable、shield |
| SE O21 | 6304 | BUFF_DURATION_INCREASE +0.7、DAMAGE_REDUCTION_RATE +0.3 | `&6夜明けの護符` | `IRON_BLOCK` | status、notable、defense |
| SE W1_3 | 6315 | KNOCKBACK_RESISTANCE +1.2、RANGED_DEFENSE +1 | `&6避雷の外郭` | `SHIELD` | status、notable、defense |
| SE W2_3 | 6324 | DAMAGE_REDUCTION_RATE +0.3、HP_REGEN +0.7、MAX_HEALTH +7 | `&6防陣の杭` | `IRON_BLOCK` | status、notable、defense |
| SE W3_3 | 6333 | MAGIC_DEFENSE +1、MAX_SHIELD +3 | `&6シールドプレート` | `SHIELD` | status、notable、shield |
| SE W4_3 | 6342 | BUFF_DURATION_INCREASE +0.8、DAMAGE_REDUCTION_RATE +0.2 | `&6反照の鏡面` | `GLOWSTONE_DUST` | status、notable、light |
| SE W5_3 | 6351 | MAX_MANA +7、MP_REGEN +1.8、SHIELD_RECHARGE_REDUCTION +0.3 | `&6盾座の留金` | `PRISMARINE_CRYSTALS` | status、notable、shield |
| SE GL | 6374 | MAX_MANA +6、MAX_SHIELD +4 | `&b盾座の門` | `WARPED_FENCE_GATE` | status、gateway、shield |
| SE GH | 6376 | DAMAGE_REDUCTION_RATE +0.3、MAX_HEALTH +7 | `&b金環の門` | `WARPED_FENCE_GATE` | status、gateway、defense |
| SE K1 | 6378 | DAMAGE_REDUCTION_RATE +0.6、MAGIC_ATTACK -2、MAX_SHIELD +6 | `&c天幕の結界` | `NETHER_STAR` | status、keystone、shield |
| SE K2 | 6380 | KNOCKBACK_RESISTANCE +1.2、SHIELD_RECHARGE_REDUCTION +0.4、SKILL_DAMAGE_INCREASE -1.6 | `&c不落の星城` | `NETHER_STAR` | status、keystone、shield |
