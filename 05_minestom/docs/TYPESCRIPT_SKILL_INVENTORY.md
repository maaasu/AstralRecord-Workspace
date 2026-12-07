# TypeScript移植用スキル棚卸し

基準は `develop` の `6c0614096ad3a25a81a108088372e02cf2e37dd6`（作業コミット `f781d7251` と同一ツリー）。[スキル原本](../../40_filebase/30.features.skill)に定義された **120件**を確認した。この版では全件で `id` と `implementationId` が一致する。分類は名前やGUIタグではなく `passive` オブジェクトの有無で分ける。**アクティブ96件／パッシブ24件**。Javaのアクティブ実行入口には、96件に加え、回避経由で呼ばれるパッシブのブリンクが登録されている。

現在の同梱範囲は [承認済み成果物のマニフェスト](../src/main/resources/dev/astralrecord/dev2/feature/scripting/seed/current.json) を参照。この一覧は着手前の分類で、全件のTypeScript移植、または旧版との実機一致を示すものではない。

## アクティブ：発動処理別

すべてのアクティブは [SkillActions](../src/main/java/dev/astralrecord/dev2/core/SkillActions.java) の職業・レベル・ステータス・武器チェック、[SkillCasting](../src/main/java/dev/astralrecord/dev2/feature/skill/SkillCasting.java) の詠唱・消費・クールタイムを経て、[SkillEffects](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/SkillEffects.java) から発動する。発動成功後に弓の継承効果・スペルステップやアーケインフローへ通知する。分類は移植順を考えるためのJava実装上のグループで、ゲーム内の職業分類ではない。

| 現行の処理 | Git管理下の実装ID |
|---|---|
| [冒険者・基礎発動](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/SkillEffects.java)（6） | `adventurer_astral_edge`, `adventurer_blast_arrow`, `adventurer_lightning_bolt`, `adventurer_mana_burst`, `adventurer_quick_shot`, `adventurer_smash` |
| 職業共通・単体／範囲技（移植前の分類）（18） | `wizard_self_heal`, `mage_heal_aura`, `mage_fireball`, `mage_frost_blizzard`, `wizard_prismatic_dart`, `wizard_arcane_lance`, `wizard_mana_siphon`, `hunter_fade_shot`, `sharpshooter_ricochet_arrow`, `sharpshooter_piercing_line`, `swordmaster_heartseeker`, `swordmaster_mirage_retreat`, `swordmaster_crescent_duet`, `swordmaster_star_cleave`, `swordmaster_blade_tempest`, `swordmaster_vortex_edge`, `swordmaster_gale_reaper`, `paladin_shield_impact` |
| [剣聖・剣舞系](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/MeleeMigrationEffects.java)（9） | `swordmaster_crimson_drive`, `swordmaster_flame_lotus`, `swordmaster_frost_bloom`, `swordmaster_thunder_line`, `swordmaster_trinity_edge`, `swordmaster_overdrive`, `swordmaster_serene_mend`, `swordmaster_riposte`, `swordmaster_revenge_accel` |
| [遠距離・射撃継承／罠・シャドウ](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/RangedMigrationEffects.java)（18） | `archer_heal_arrow_alpha`, `hunter_heal_arrow`, `hunter_arrow_rain`, `hunter_build_up`, `hunter_crash_arrow`, `sharpshooter_fire_arrow`, `sharpshooter_ice_arrow`, `sharpshooter_glacial_trap`, `sharpshooter_phantom_shot`, `sharpshooter_spreading_ambition`, `sharpshooter_thermal_break`, `phantom_archer_shadow_stitch`, `phantom_archer_soul_pierce`, `phantom_archer_eclipse_shot`, `phantom_archer_dread_bloom`, `phantom_archer_echo_volley`, `phantom_archer_spectral_sentry`, `phantom_archer_mist_retreat` |
| [魔術・飛翔体／設置／支援](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/MagicMigrationEffects.java)（28） | `mage_frost_ball`, `mage_sparking`, `wizard_arcane_overload`, `wizard_cinder_lance`, `wizard_elemental_ball`, `wizard_elemental_prism`, `wizard_emulate_spark`, `wizard_meteor`, `wizard_mana_veil`, `wizard_rime_nova`, `wizard_storm_chain`, `wizard_triad_convergence`, `archmage_starfall`, `archmage_astral_spear`, `archmage_gravity_nova`, `archmage_orbital_volley`, `archmage_astral_ray`, `archmage_aegis_circle`, `archmage_renewal_circle`, `archmage_vigor_circle`, `archmage_stasis_circle`, `archmage_repulsion_circle`, `archmage_meteor_circle`, `archmage_heal_circle`, `archmage_clear_circle`, `archmage_bind_circle`, `archmage_celestial_circle`, `archmage_reborn_protect_circle` |
| [パラディン・防御／聖域](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/DefensiveMigrationEffects.java)（13） | `paladin_blessed_lance`, `paladin_holy_smash`, `paladin_shield_bash`, `paladin_fortress`, `paladin_guardian_chain`, `paladin_guardian_bulwark`, `paladin_guardian_renewal`, `paladin_holy_reprieve`, `paladin_guardian_protect`, `paladin_holy_field`, `paladin_holy_smite`, `paladin_holy_control`, `paladin_shield` |
| [剣士・剣技／ヘイト](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/SwordsmanMigrationEffects.java)（4） | `swordsman_flame_rush`, `swordsman_exept_stamp`, `swordsman_challenging_roar`, `swordsman_shield_drain` |

## パッシブ：発動のきっかけと状態

[SkillActions のパッシブ解決](../src/main/java/dev/astralrecord/dev2/core/SkillActions.java)は、正当なセッション、有効なプリセット、職業・ツリー許可、レベル、ステータスを確認する。通常はバインド済みの候補、不要と明示した2件は習得済みの候補から、最高レベルを採る。一律の「毎tickで実行」にせず、該当するきっかけを保つ。

| 実装ID | 現行のきっかけ／保持する状態 |
|---|---|
| `administrator_just_dodge` | ドッジした時に受付をセットし、被弾判定時に消費。受付期限・ENG・成功表示 |
| `administrator_shield_recharge` | 戦闘tick／レベル上昇時にシールド再充填条件を適用。待機、充填の間隔 |
| `adventurer_meditation` | スニーク継続と自然回復。開始tick・完了・詠唱／被弾などで中断 |
| `archer_air_shift` | 空中スニーク入力。ENG・移動方向・着地までの使用済みフラグ。バインド不要 |
| `archer_starweave_followup` | 通常弓の命中後の追撃。対象／距離／武器／バインドを追撃時にも確認 |
| `archmage_phoenix_resonance` | [直接命中](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/ArchmagePhoenixEffects.java)で召喚を開始・更新。対象、召喚本体、エネルギーと陣内の対象 |
| `hunter_spell_step` | [遠距離スキルの発動成功](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/RangedMigrationEffects.java)で次の使用に備える。短い受付期限・消費有無 |
| `mage_arcane_flow` | [詠唱前と発動成功後](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/MagicArcaneFlow.java)。直前に成功した発動IDを保持し、次の魔法詠唱が別IDの場合に参照 |
| `mage_blink` | 空中ドッジから通常詠唱の入口を利用。他の空中ドッジへ分岐する条件と着地点の安全判定を維持 |
| `melee_dual_crest` | [直接近接命中](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/MeleeMigrationEffects.java)。命中の回数・間隔・期限・遅延追撃・消費／クールタイム |
| `paladin_defense_conversion` | 被ダメージ計算で使う一般防御値の組み立て時。永続・一時状態なし |
| `paladin_divine_chaser` | 対応する聖技が命中した後の[遅延追撃](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/DefensiveMigrationEffects.java) |
| `paladin_guard_convert` | 戦闘tickと被弾。ガード上限・獲得値・減衰タイミング |
| `phantom_archer_curse_weaving` | [マーク付き対象への対応スキル命中](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/PhantomArcherMigrationEffects.java)。承認済み宣言でソウルピアースにだけ層数分の補正を追加。エクリプスは対象外 |
| `phantom_archer_spectral_attunement` | [通常弓の命中](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/RangedNormalBow.java)。武器を維持している場合に対象へマークを付与 |
| `phantom_archer_wraith_step` | ミストリトリートで特殊矢を予約し、対応遠距離スキルで消費。期限とバインドを参照 |
| `sharpshooter_inheritance_mastery` | 対応スキル発動後、通常弓の準備・着弾、および一部のクールタイム算出。継承元・使用状態 |
| `swordmaster_seijaku_issen` | 入力でカウンターを構え、被弾時に判定。武器・受付期限・反撃の蓄積 |
| `swordsman_bastion_strike` | 被弾でシールドを失う見込みの時。シールド、MP、クールタイム、防いだ攻撃 |
| `swordsman_shield_activate` | 戦闘tick、死亡復帰、レベル上昇。通常シールドを有効にする。バインド不要 |
| `wizard_burn_meteor_strike` | [燃焼が付与](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/WizardPassiveEffects.java)された時。範囲・リソース消費・隕石 |
| `wizard_lightning_strike` | 感電が付与された時。対象・範囲・リソース消費・雷撃 |
| `wizard_prism_condition` | 状態異常が付与された時。位置を固定した回復陣の寿命 |
| `wizard_spectral_orrery` | 属性魔法が命中した時。属性の履歴、予約済み演出・遅延解放 |

セッション・ワールド・武器・バインドの再確認、状態異常の付与／解除、遅延処理の中断や演出の破棄も同じ結果に含める。動的差し替えで途中の発動が別版へ乗り換わらないよう、新旧の定義を処理単位で区別する。旧Javaは比較用の基準で、本番で同一効果を二重実行する前提ではない。

## 実稼働のAPIとは別に確認する

- この120件はGit上の調査数。稼働中のAPIは、最後に成功したシードの公開世代、反映時点、環境により件数や定義が異なり得る。ここでは実際のAPIの全件取得や実機確認はしていない。
- [MasterData](../src/main/java/dev/astralrecord/dev2/infrastructure/master/MasterData.java) は成功済みシードを確認し、`Skill/details` のページをクラス等と同一の公開世代で読み込み、公開前に世代とシードを再確認する。移植環境もAPIから受け取るJSONを正本とし、YAMLを直接読ませたり定義値をTS側で別管理したりしない。
- リリース前に対象環境の一つの公開世代を指定し、APIの `id → implementationId → 発動種別` を移植側の登録表と照合する。欠落、重複、未対応の型、世代混在、アクティブ／パッシブの差を記録し、不正な候補は公開しない。

## 先行移植の合格条件

1. **セルフヒール／[現行効果](../src/main/java/dev/astralrecord/dev2/feature/skill/effect/MagicSkillEffects.java)**
   スキルレベル・シジルを反映済みの入力を使い、最大HP基準、支援力、被回復補正と回復阻害を維持する。既存の[回復テスト](../src/test/java/dev/astralrecord/dev2/feature/skill/effect/SkillEffectsTest.java)では、最大HP20・残HP10・回復率20%・支援力50・被回復補正20で **HP17.2**。満タン／回復阻害中も現行と同じ発動受付・初期演出とし、HP増加・回復イベント・回復成功時限定の演出は出さない。詠唱キャンセル時は回復せず、リソース消費・クールタイム・発動音のタイミングは通常の発動と同じにする。
2. **ディフェンスコンバージョン／[現行処理](../src/main/java/dev/astralrecord/dev2/core/SkillActions.java)**
   有効にバインドしている時だけ、負値を0として扱った攻撃力の20%を一般防御に加える。例：攻撃力100なら一般防御への加算は20。既存のバフ計算より前、かつ一般防御だけに適用し、属性別防御や状態異常の継続ダメージへ一律に加えない。未習得・未バインド・許可なし・切替後の旧キャラでは加算しない。数値比較のほか、実際の被ダメージ計算経路でも確認する。

両方とも同じ入力で旧版と候補版を別々に実行して、自動テストで結果・副作用を比較する。合格後、Java版／統合版で発動、表示、効果音を別々に確認する。TS化に合わせた数値調整や仕様変更はここに混ぜない。
