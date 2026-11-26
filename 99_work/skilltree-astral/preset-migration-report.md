# 星脈移行の検証記録

旧スキルツリー `starter` から星脈スキルツリー `astral` への移行で、旧構造・旧ノードの削除、進行プリセットの整理、ノードカタログの照合を行った記録。

## 進行プリセット

- 職業ビルドの進行プリセット41件は、旧ツリーのノードIDを前提にしていたため、ユーザーの判断で削除した（2026-11-26）。`00_docs/20_ゲームデザイン設計書/data/class_stat_remake.yml` の職業別 `presets` 参照も外した。
- 残した冒険者の章クリア用3件（`adventurer_chapter_1_clear`〜`adventurer_chapter_3_clear`）は、`rebuild_presets.py` で `astral` のノードへ組み直した。象限と PP の方角は `preset_routes.json` に記録する。

## 成立規則

- エディターの `ProgressionPresetValidation.ValidateAsync` は、ID・ファイル名、職業とビルドの一意性、行順、ノード参照、装備、技能種別、技能レベル・シジルを検査する。技能使用許可は現在職の `usableSkills`、購入ノードの `skill` 効果、装備中の有効なスキルブックの `usableSkills` を合算する。
- ゲーム内適用時は `progressionPresetClassLevels` が、現在職に行の職業Lv、祖先職に子の `unlockClassLevel` の指定値を再帰的に割り当てる。複数経路では最大値を使う。
- `prepareProgressionPresetNodes` のPP予算はプレイヤーLv−1、CP予算は職業ごとに職業Lv−1。各ノードの必要プレイヤーLvと職業系統を満たし、非空の購入集合では配置済みのrootから購入済みの無向辺だけで全件に到達する必要がある。
- 再構築時は前の行のノードをすべて保持し、残高で追加購入できる隣接ノードがないところまで配分する。


## 旧構造とノード

削除は `structures/starter.json` と未配置のノード定義913件。削除対象の `skill` 効果は0件。現存する配置とノード定義は各4,085件。

削除したID範囲　1085〜1140、1215〜1281、1300〜1346、1356〜1360、1362〜1377、1379〜1395、1397〜1416、1418〜1434、1436〜1455、1457〜1473、1475〜1487、1535〜1774、2000〜2239、2243〜2254、2269〜2388、2396〜2401

## カタログの照合

効果の種別、スキルIDまたはステータス、補正型、値を組として比較した。効果が一致する旧専門パッケージは現存する代表IDと表示に統合した。ハンター・メイジと二次職6職の星脈表は維持した。

### 残したカタログID（175件）

- `skill-administrator-just-dodge`、`skill-administrator-shield-recharge`
- `skill-adventurer-meditation`
- `skill-archmage-astral-ray`、`skill-archmage-bind-circle`、`skill-archmage-celestial-circle`、`skill-archmage-clear-circle`、`skill-archmage-heal-circle`、`skill-archmage-reborn-protect-circle`
- `skill-hunter-build-up`、`skill-hunter-crash-arrow`、`skill-hunter-heal-arrow`、`skill-hunter-spell-step`
- `skill-mage-arcane-flow`、`skill-mage-fireball`、`skill-mage-frost-ball`、`skill-mage-frost-blizzard`、`skill-mage-sparking`
- `skill-paladin-defense-conversion`、`skill-paladin-divine-chaser`、`skill-paladin-fortress`、`skill-paladin-guard-convert`、`skill-paladin-guardian-chain`、`skill-paladin-guardian-protect`、`skill-paladin-holy-control`、`skill-paladin-holy-field`、`skill-paladin-holy-smash`、`skill-paladin-holy-smite`、`skill-paladin-shield`、`skill-paladin-shield-bash`、`skill-paladin-shield-impact`
- `skill-phantom-archer-heal-arrow-alpha`、`skill-phantom-archer-phantom-shot`
- `skill-sharpshooter-fire-arrow`、`skill-sharpshooter-heal-arrow-alpha`、`skill-sharpshooter-ice-arrow`、`skill-sharpshooter-inheritance-mastery`、`skill-sharpshooter-phantom-shot`、`skill-sharpshooter-spreading-ambition`
- `skill-swordmaster-blade-tempest`、`skill-swordmaster-crescent-duet`、`skill-swordmaster-crimson-drive`、`skill-swordmaster-flame-lotus`、`skill-swordmaster-frost-bloom`、`skill-swordmaster-gale-reaper`、`skill-swordmaster-heartseeker`、`skill-swordmaster-mirage-retreat`、`skill-swordmaster-overdrive`、`skill-swordmaster-revenge-accel`、`skill-swordmaster-riposte`、`skill-swordmaster-seijaku-issen`、`skill-swordmaster-serene-mend`、`skill-swordmaster-star-cleave`、`skill-swordmaster-thunder-line`、`skill-swordmaster-trinity-edge`、`skill-swordmaster-vortex-edge`
- `skill-swordsman-bastion-strike`、`skill-swordsman-exept-stamp`、`skill-swordsman-flame-rush`、`skill-swordsman-shield-drain`
- `skill-wizard-burn-meteor-strike`、`skill-wizard-elemental-ball`、`skill-wizard-elemental-prism`、`skill-wizard-emulate-spark`、`skill-wizard-lightning-strike`、`skill-wizard-meteor`、`skill-wizard-prism-condition`、`skill-wizard-self-heal`
- `status-accuracy-flat-0-5`
- `status-adventurer-acrobatics-notable`、`status-adventurer-focus-keystone`、`status-adventurer-full-force-keystone`、`status-adventurer-great-tree-gateway`、`status-adventurer-hawk-eye-notable`、`status-adventurer-heavy-strike-notable`、`status-adventurer-iron-wall-notable`、`status-adventurer-mana-flow-notable`、`status-adventurer-rapid-shot-notable`、`status-adventurer-spell-power-notable`、`status-adventurer-star-blessing-notable`、`status-adventurer-stargazer-cost-keystone`、`status-adventurer-stargazer-gateway`、`status-adventurer-steadfast-notable`、`status-adventurer-strength-gateway`、`status-adventurer-strength-notable`、`status-adventurer-unyielding-keystone`、`status-adventurer-vigor-notable`、`status-adventurer-wind-gateway`、`status-adventurer-wisdom-notable`
- `status-agility-flat-1`
- `status-archmage-07-normal`、`status-archmage-14-normal`、`status-archmage-18-normal`
- `status-attack-flat-1`
- `status-critical-damage-flat-1`
- `status-defense-flat-1`
- `status-dexterity-flat-1`
- `status-hunter-shield-break-ring`
- `status-intelligence-flat-1`
- `status-knockback-resistance-flat-1`
- `status-magic-attack-flat-1`、`status-magic-defense-flat-1`
- `status-max-energy-flat-3`、`status-max-energy-flat-5`、`status-max-health-flat-10`、`status-max-health-flat-5`、`status-max-mana-flat-10`、`status-max-mana-flat-5`
- `status-melee-defense-flat-1`
- `status-movement-speed-flat-1`
- `status-mp-regen-flat-1`
- `status-normal-attack-damage-increase-flat-0-5`
- `status-paladin-holy-mana`
- `status-pp-combat-major`、`status-pp-defense-notable`、`status-pp-east-arrow`、`status-pp-energy-major`、`status-pp-foundation-attributes`、`status-pp-foundation-defense`、`status-pp-foundation-energy-mobility`、`status-pp-foundation-life-mana`、`status-pp-foundation-offense`、`status-pp-foundation-resources`、`status-pp-mobility-notable`、`status-pp-north-ember`、`status-pp-offense-notable`、`status-pp-resource-notable`、`status-pp-south-grove`、`status-pp-south-stone`、`status-pp-west-astral`、`status-pp-west-azure`
- `status-ranged-attack-flat-1`
- `status-shield-recharge-reduction-flat-0-5`
- `status-skill-damage-increase-flat-0-5`
- `status-strength-flat-1`
- `status-super-critical-damage-flat-1`
- `status-swordmaster-common-accuracy`、`status-swordmaster-sword-dance-critical`
- `status-swordsman-combo-training-notable`、`status-swordsman-critical-ring`、`status-swordsman-critical-stance-notable`、`status-swordsman-fatal-slash-notable`、`status-swordsman-fierce-blade-gateway`、`status-swordsman-fighting-spirit-notable`、`status-swordsman-fortification-keystone`、`status-swordsman-frontline-shield-notable`、`status-swordsman-guardian-gateway`、`status-swordsman-guardian-oath-notable`、`status-swordsman-honed-blade-notable`、`status-swordsman-immovable-stance-notable`、`status-swordsman-iron-armor-notable`、`status-swordsman-iron-cutter-notable`、`status-swordsman-iron-will-notable`、`status-swordsman-max-shield-ring`、`status-swordsman-rampart-gateway`、`status-swordsman-readiness-notable`、`status-swordsman-reckless-sword-keystone`、`status-swordsman-restored-shield-notable`、`status-swordsman-robust-body-notable`、`status-swordsman-shield-break-gateway`、`status-swordsman-shield-crusher-notable`、`status-swordsman-shield-training-notable`、`status-swordsman-siege-strike-keystone`、`status-swordsman-steel-body-notable`、`status-swordsman-step-in-notable`、`status-swordsman-sturdy-shield-notable`、`status-swordsman-super-critical-flash-notable`、`status-swordsman-super-critical-ring`、`status-swordsman-swift-step-notable`、`status-swordsman-swordsman-pride-notable`、`status-swordsman-three-realms-notable`、`status-swordsman-unfallen-shield-keystone`、`status-swordsman-warding-shield-notable`
- `status-three-element-resistance-flat-0-5`
- `status-vitality-flat-1`

### 削除したカタログID（201件）

- `status-accuracy-flat-1`
- `status-archmage-01-normal`、`status-archmage-01-notable`、`status-archmage-02-normal`、`status-archmage-02-notable`、`status-archmage-03-normal`、`status-archmage-03-notable`、`status-archmage-04-normal`、`status-archmage-04-notable`、`status-archmage-05-normal`、`status-archmage-05-notable`、`status-archmage-06-normal`、`status-archmage-06-notable`、`status-archmage-07-notable`、`status-archmage-08-normal`、`status-archmage-08-notable`、`status-archmage-09-normal`、`status-archmage-09-notable`、`status-archmage-10-normal`、`status-archmage-10-notable`、`status-archmage-11-normal`、`status-archmage-11-notable`、`status-archmage-12-normal`、`status-archmage-12-notable`、`status-archmage-13-normal`、`status-archmage-13-notable`、`status-archmage-14-notable`、`status-archmage-15-normal`、`status-archmage-15-notable`、`status-archmage-16-normal`、`status-archmage-16-notable`、`status-archmage-17-normal`、`status-archmage-17-notable`、`status-archmage-18-notable`、`status-archmage-19-normal`、`status-archmage-19-notable`、`status-archmage-20-normal`、`status-archmage-20-notable`、`status-archmage-21-normal`、`status-archmage-21-notable`
- `status-cast-time-reduction-flat-2-5`
- `status-hunter-energy-cost-ring`、`status-hunter-energy-notable`、`status-hunter-movement-notable`、`status-hunter-ranged-notable`、`status-hunter-shield-break-notable`
- `status-luck-flat-1`
- `status-mage-arcane-notable`、`status-mage-fire-notable`、`status-mage-fire-ring`、`status-mage-ice-notable`、`status-mage-ice-ring`、`status-mage-lightning-notable`、`status-mage-lightning-ring`
- `status-magic-defense-energy-regen-flat-1`
- `status-mana-cost-reduction-flat-2-5`
- `status-max-energy-dual-regen-flat`、`status-max-energy-energy-regen-flat`、`status-max-energy-mp-regen-flat`、`status-max-mana-mp-regen-flat`
- `status-paladin-common-defense`、`status-paladin-common-defense-notable`、`status-paladin-common-health`、`status-paladin-common-health-notable`、`status-paladin-common-magic-defense`、`status-paladin-common-magic-defense-notable`、`status-paladin-common-path`、`status-paladin-guardian-defense`、`status-paladin-guardian-defense-notable`、`status-paladin-guardian-health`、`status-paladin-guardian-health-notable`、`status-paladin-guardian-life-steal`、`status-paladin-guardian-life-steal-notable`、`status-paladin-guardian-magic-defense`、`status-paladin-guardian-magic-defense-notable`、`status-paladin-guardian-offense`、`status-paladin-guardian-offense-notable`、`status-paladin-guardian-path`、`status-paladin-guardian-recovery`、`status-paladin-guardian-recovery-notable`、`status-paladin-holy-bastion`、`status-paladin-holy-bastion-notable`、`status-paladin-holy-mana-notable`、`status-paladin-holy-offense`、`status-paladin-holy-offense-notable`、`status-paladin-holy-path`、`status-paladin-holy-recharge`、`status-paladin-holy-recharge-notable`、`status-paladin-holy-shield`、`status-paladin-holy-shield-notable`、`status-paladin-holy-support`、`status-paladin-holy-support-notable`
- `status-ranged-accuracy-flat-1`
- `status-sharpshooter-common-evasion`、`status-sharpshooter-common-evasion-notable`、`status-sharpshooter-common-path`、`status-sharpshooter-common-power`、`status-sharpshooter-common-power-notable`、`status-sharpshooter-common-resource`、`status-sharpshooter-common-resource-notable`、`status-sharpshooter-fire-arrow`、`status-sharpshooter-fire-arrow-notable`、`status-sharpshooter-ice-arrow`、`status-sharpshooter-ice-arrow-notable`、`status-sharpshooter-rapid-evasion`、`status-sharpshooter-rapid-evasion-notable`、`status-sharpshooter-rapid-lightning`、`status-sharpshooter-rapid-lightning-notable`、`status-sharpshooter-rapid-normal`、`status-sharpshooter-rapid-normal-notable`、`status-sharpshooter-rapid-path`、`status-sharpshooter-rapid-power`、`status-sharpshooter-rapid-power-notable`、`status-sharpshooter-rapid-speed`、`status-sharpshooter-rapid-speed-notable`、`status-sharpshooter-rapid-sustain`、`status-sharpshooter-rapid-sustain-notable`、`status-sharpshooter-sniper-accuracy`、`status-sharpshooter-sniper-accuracy-notable`、`status-sharpshooter-sniper-critical`、`status-sharpshooter-sniper-critical-notable`、`status-sharpshooter-sniper-evasion`、`status-sharpshooter-sniper-evasion-notable`、`status-sharpshooter-sniper-lightning`、`status-sharpshooter-sniper-lightning-notable`、`status-sharpshooter-sniper-path`、`status-sharpshooter-sniper-power`、`status-sharpshooter-sniper-power-notable`、`status-sharpshooter-sniper-super-critical`、`status-sharpshooter-sniper-super-critical-notable`
- `status-swordmaster-common-accuracy-notable`、`status-swordmaster-common-defense`、`status-swordmaster-common-defense-notable`、`status-swordmaster-common-offense`、`status-swordmaster-common-offense-notable`、`status-swordmaster-common-path`、`status-swordmaster-sword-dance-combo`、`status-swordmaster-sword-dance-combo-notable`、`status-swordmaster-sword-dance-critical-notable`、`status-swordmaster-sword-dance-energy`、`status-swordmaster-sword-dance-energy-notable`、`status-swordmaster-sword-dance-finale`、`status-swordmaster-sword-dance-finale-notable`、`status-swordmaster-sword-dance-path`、`status-swordmaster-sword-dance-speed`、`status-swordmaster-sword-dance-speed-notable`、`status-swordmaster-sword-dance-sustain`、`status-swordmaster-sword-dance-sustain-notable`、`status-swordmaster-sword-saint-cooldown`、`status-swordmaster-sword-saint-cooldown-notable`、`status-swordmaster-sword-saint-critical`、`status-swordmaster-sword-saint-critical-notable`、`status-swordmaster-sword-saint-foresight`、`status-swordmaster-sword-saint-foresight-notable`、`status-swordmaster-sword-saint-parry`、`status-swordmaster-sword-saint-parry-notable`、`status-swordmaster-sword-saint-path`、`status-swordmaster-sword-saint-penetration`、`status-swordmaster-sword-saint-penetration-notable`、`status-swordmaster-sword-saint-strike`、`status-swordmaster-sword-saint-strike-notable`
- `status-swordsman-critical-notable`、`status-swordsman-max-shield-notable`、`status-swordsman-shield-break-speed-notable`、`status-swordsman-shield-break-speed-ring`、`status-swordsman-shield-recharge-notable`、`status-swordsman-shield-recharge-ring`、`status-swordsman-super-critical-notable`
- `status-wizard-arcane-cast`、`status-wizard-arcane-cast-notable`、`status-wizard-arcane-intelligence`、`status-wizard-arcane-intelligence-notable`、`status-wizard-arcane-magic`、`status-wizard-arcane-magic-notable`、`status-wizard-arcane-mana`、`status-wizard-arcane-mana-notable`、`status-wizard-arcane-path`、`status-wizard-arcane-penetration`、`status-wizard-arcane-penetration-notable`、`status-wizard-arcane-skill-damage`、`status-wizard-arcane-skill-damage-notable`、`status-wizard-common-intelligence`、`status-wizard-common-intelligence-notable`、`status-wizard-common-magic`、`status-wizard-common-magic-notable`、`status-wizard-common-mana`、`status-wizard-common-mana-notable`、`status-wizard-common-path`、`status-wizard-elemental-fire`、`status-wizard-elemental-fire-notable`、`status-wizard-elemental-fire-penetration`、`status-wizard-elemental-fire-penetration-notable`、`status-wizard-elemental-ice`、`status-wizard-elemental-ice-notable`、`status-wizard-elemental-ice-penetration`、`status-wizard-elemental-ice-penetration-notable`、`status-wizard-elemental-lightning`、`status-wizard-elemental-lightning-notable`、`status-wizard-elemental-lightning-penetration`、`status-wizard-elemental-lightning-penetration-notable`、`status-wizard-elemental-path`

### カタログIDのないファントムアーチャーの表現

技能17件はすべて維持。`MAX_ENERGY +5` の効果は現存する「蒼穹の星脈」（2566）に統合。削除したステータス表現は次のとおり。

幽弓の星路、霊矢の星環、幽弓の極星、幻歩の星環、虚歩の極星、冥脈の極星、影縫いの星路、衰印の星環、蝕印の極星、盲印の星環、闇幕の極星、永影の星環、長夜の極星、影撃の星環、連影の極星、破防の星環、影穿の極星、狩印の星環、影狩の極星、幻影の星路、霊招の星環、百鬼招来の極星、幻撃の星環、幻軍の極星、霊泉の星環、幽泉の極星、省霊の星環、霊環の極星、霊弓循環の星環、幽弓循環の極星、霊渡りの星環、幽界渡りの極星。
