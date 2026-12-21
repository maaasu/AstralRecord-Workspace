# テーブル定義一覧

SQL Server の各 DB について、正本初期化 SQL（`init.sql`）、差分 SQL（`migrations/`）、およびテーブル定義 Markdown を一覧化します。

migration の適用・DB 再構築・リセット・建築移行・ワールド配置取り込みの実行手順は [60_tool/db/](../../../60_tool/db/) 配下の各ツール README（`migrate-game` / `migrate-history` / `migrate-management` / `builder-migration` / `rebuild` / `reset-keep-notes` / `world-placement`）を参照してください。

## DB・正本 SQL 一覧

| DB | 役割 | 正本 SQL | 差分 `migrations/` |
|:--|:--|:--|:--|
| `AstralRecord` | プレイヤー、アカウント、所持品、装備個体、防衛戦などの動的データ | [AstralRecord/init.sql](AstralRecord/init.sql) | `AstralRecord/migrations/` |
| `MasterDataDB` | `40_filebase` 由来の配信用マスタデータ | [MasterDataDB/init.sql](MasterDataDB/init.sql) | なし（`init.sql` 再作成・Seeder 同期） |
| `HistoryDB` | ログイン・プレイヤー行動履歴データ | [HistoryDB/init.sql](HistoryDB/init.sql) | `HistoryDB/migrations/` |
| `ManagementDB` | リセットしないプレイヤー識別・運営・認証・寄付・建築チケット・公開通知情報 | [ManagementDB/init.sql](ManagementDB/init.sql) · [builder.sql](ManagementDB/builder.sql) | `ManagementDB/migrations/` |
| `WorldPlacementDB` | ワールド配置スナップショット（`WorldPlacementDevDB` / `WorldPlacementDB`） | [WorldPlacementDB/init.sql](WorldPlacementDB/init.sql) | なし |

## AstralRecord

| テーブル | 定義 |
|:--|:--|
| `dbo.account` | [AstralRecord/dbo.account.md](AstralRecord/dbo.account.md) |
| `dbo.account_benefit_operation` | [AstralRecord/dbo.account_benefit_operation.md](AstralRecord/dbo.account_benefit_operation.md) |
| `dbo.account_benefits` | [AstralRecord/dbo.account_benefits.md](AstralRecord/dbo.account_benefits.md) |
| `dbo.account_class_progress` | [AstralRecord/dbo.account_class_progress.md](AstralRecord/dbo.account_class_progress.md) |
| `dbo.account_delete_receipt` | [AstralRecord/dbo.account_delete_receipt.md](AstralRecord/dbo.account_delete_receipt.md) |
| `dbo.account_dungeon_record` | [AstralRecord/dbo.account_dungeon_record.md](AstralRecord/dbo.account_dungeon_record.md) |
| `dbo.account_guide_completion_reward` | [AstralRecord/dbo.account_guide_completion_reward.md](AstralRecord/dbo.account_guide_completion_reward.md) |
| `dbo.account_guide_step_progress` | [AstralRecord/dbo.account_guide_step_progress.md](AstralRecord/dbo.account_guide_step_progress.md) |
| `dbo.account_learned_skill` | [AstralRecord/dbo.account_learned_skill.md](AstralRecord/dbo.account_learned_skill.md) |
| `dbo.account_learned_skill_operation` | [AstralRecord/dbo.account_learned_skill_operation.md](AstralRecord/dbo.account_learned_skill_operation.md) |
| `dbo.account_learned_skill_sigil` | [AstralRecord/dbo.account_learned_skill_sigil.md](AstralRecord/dbo.account_learned_skill_sigil.md) |
| `dbo.account_mob_record` | [AstralRecord/dbo.account_mob_record.md](AstralRecord/dbo.account_mob_record.md) |
| `dbo.account_pet_state` | [AstralRecord/dbo.account_pet_state.md](AstralRecord/dbo.account_pet_state.md) |
| `dbo.account_quest_active` | [AstralRecord/dbo.account_quest_active.md](AstralRecord/dbo.account_quest_active.md) |
| `dbo.account_quest_completion` | [AstralRecord/dbo.account_quest_completion.md](AstralRecord/dbo.account_quest_completion.md) |
| `dbo.account_quest_cooldown` | [AstralRecord/dbo.account_quest_cooldown.md](AstralRecord/dbo.account_quest_cooldown.md) |
| `dbo.account_quest_objective_progress` | [AstralRecord/dbo.account_quest_objective_progress.md](AstralRecord/dbo.account_quest_objective_progress.md) |
| `dbo.account_quest_state` | [AstralRecord/dbo.account_quest_state.md](AstralRecord/dbo.account_quest_state.md) |
| `dbo.account_skilltree_state` | [AstralRecord/dbo.account_skilltree_state.md](AstralRecord/dbo.account_skilltree_state.md) |
| `dbo.account_skilltree_unlocked_node` | [AstralRecord/dbo.account_skilltree_unlocked_node.md](AstralRecord/dbo.account_skilltree_unlocked_node.md) |
| `dbo.account_waystone_unlock` | [AstralRecord/dbo.account_waystone_unlock.md](AstralRecord/dbo.account_waystone_unlock.md) |
| `dbo.defense` | [AstralRecord/dbo.defense.md](AstralRecord/dbo.defense.md) |
| `dbo.equipment_instance` | [AstralRecord/dbo.equipment_instance.md](AstralRecord/dbo.equipment_instance.md) |
| `dbo.equipment_instance_enchant` | [AstralRecord/dbo.equipment_instance_enchant.md](AstralRecord/dbo.equipment_instance_enchant.md) |
| `dbo.equipment_instance_rune` | [AstralRecord/dbo.equipment_instance_rune.md](AstralRecord/dbo.equipment_instance_rune.md) |
| `dbo.equipment_instance_stat_roll` | [AstralRecord/dbo.equipment_instance_stat_roll.md](AstralRecord/dbo.equipment_instance_stat_roll.md) |
| `dbo.equipment_loadout` | [AstralRecord/dbo.equipment_loadout.md](AstralRecord/dbo.equipment_loadout.md) |
| `dbo.equipment_loadout_slot` | [AstralRecord/dbo.equipment_loadout_slot.md](AstralRecord/dbo.equipment_loadout_slot.md) |
| `dbo.equipment_nexus_operation` | [AstralRecord/dbo.equipment_nexus_operation.md](AstralRecord/dbo.equipment_nexus_operation.md) |
| `dbo.equipment_nexus_registration` | [AstralRecord/dbo.equipment_nexus_registration.md](AstralRecord/dbo.equipment_nexus_registration.md) |
| `dbo.equipment_orb_operation` | [AstralRecord/dbo.equipment_orb_operation.md](AstralRecord/dbo.equipment_orb_operation.md) |
| `dbo.inventory` | [AstralRecord/dbo.inventory.md](AstralRecord/dbo.inventory.md) |
| `dbo.inventory_entry` | [AstralRecord/dbo.inventory_entry.md](AstralRecord/dbo.inventory_entry.md) |
| `dbo.login_bonus_claim` | [AstralRecord/dbo.login_bonus_claim.md](AstralRecord/dbo.login_bonus_claim.md) |
| `dbo.market_account_state` | [AstralRecord/dbo.market_account_state.md](AstralRecord/dbo.market_account_state.md) |
| `dbo.market_listing` | [AstralRecord/dbo.market_listing.md](AstralRecord/dbo.market_listing.md) |
| `dbo.market_listing_create_receipt` | [AstralRecord/dbo.market_listing_create_receipt.md](AstralRecord/dbo.market_listing_create_receipt.md) |
| `dbo.market_listing_source` | [AstralRecord/dbo.market_listing_source.md](AstralRecord/dbo.market_listing_source.md) |
| `dbo.market_price_snapshot` | [AstralRecord/dbo.market_price_snapshot.md](AstralRecord/dbo.market_price_snapshot.md) |
| `dbo.market_transaction` | [AstralRecord/dbo.market_transaction.md](AstralRecord/dbo.market_transaction.md) |
| `dbo.market_web_purchase` | [AstralRecord/dbo.market_web_purchase.md](AstralRecord/dbo.market_web_purchase.md) |
| `dbo.network_vip` | [AstralRecord/dbo.network_vip.md](AstralRecord/dbo.network_vip.md) |
| `dbo.paid_services` | [AstralRecord/dbo.paid_services.md](AstralRecord/dbo.paid_services.md) |
| `dbo.pet_instance` | [AstralRecord/dbo.pet_instance.md](AstralRecord/dbo.pet_instance.md) |
| `dbo.pet_operation` | [AstralRecord/dbo.pet_operation.md](AstralRecord/dbo.pet_operation.md) |
| `dbo.player_admin_edit_drain` | [AstralRecord/dbo.player_admin_edit_drain.md](AstralRecord/dbo.player_admin_edit_drain.md) |
| `dbo.player_admin_edit_operation` | [AstralRecord/dbo.player_admin_edit_operation.md](AstralRecord/dbo.player_admin_edit_operation.md) |
| `dbo.player_admin_edit_session` | [AstralRecord/dbo.player_admin_edit_session.md](AstralRecord/dbo.player_admin_edit_session.md) |
| `dbo.player_admin_server_runtime` | [AstralRecord/dbo.player_admin_server_runtime.md](AstralRecord/dbo.player_admin_server_runtime.md) |
| `dbo.player_mail_delivery` | [AstralRecord/dbo.player_mail_delivery.md](AstralRecord/dbo.player_mail_delivery.md) |
| `dbo.player_mail_state` | [AstralRecord/dbo.player_mail_state.md](AstralRecord/dbo.player_mail_state.md) |
| `dbo.player_state_snapshot` | [AstralRecord/dbo.player_state_snapshot.md](AstralRecord/dbo.player_state_snapshot.md) |
| `dbo.release_note` | [AstralRecord/dbo.release_note.md](AstralRecord/dbo.release_note.md) |
| `dbo.release_notification_outbox` | [AstralRecord/dbo.release_notification_outbox.md](AstralRecord/dbo.release_notification_outbox.md) |
| `dbo.schema_migration` | [AstralRecord/dbo.schema_migration.md](AstralRecord/dbo.schema_migration.md) |
| `dbo.skill_bind_preset` | [AstralRecord/dbo.skill_bind_preset.md](AstralRecord/dbo.skill_bind_preset.md) |
| `dbo.skilltree_account_session` | [AstralRecord/dbo.skilltree_account_session.md](AstralRecord/dbo.skilltree_account_session.md) |
| `dbo.skilltree_definition_generation` | [AstralRecord/dbo.skilltree_definition_generation.md](AstralRecord/dbo.skilltree_definition_generation.md) |
| `dbo.skilltree_migration_operation` | [AstralRecord/dbo.skilltree_migration_operation.md](AstralRecord/dbo.skilltree_migration_operation.md) |
| `dbo.skilltree_operation` | [AstralRecord/dbo.skilltree_operation.md](AstralRecord/dbo.skilltree_operation.md) |
| `dbo.skilltree_server_player_view` | [AstralRecord/dbo.skilltree_server_player_view.md](AstralRecord/dbo.skilltree_server_player_view.md) |
| `dbo.skilltree_server_runtime` | [AstralRecord/dbo.skilltree_server_runtime.md](AstralRecord/dbo.skilltree_server_runtime.md) |
| `dbo.trade_commit` | [AstralRecord/dbo.trade_commit.md](AstralRecord/dbo.trade_commit.md) |
| `dbo.user` | [AstralRecord/dbo.user.md](AstralRecord/dbo.user.md) |
| `dbo.user_setting` | [AstralRecord/dbo.user_setting.md](AstralRecord/dbo.user_setting.md) |
| `dbo.web_login_challenge` | [AstralRecord/dbo.web_login_challenge.md](AstralRecord/dbo.web_login_challenge.md) |

## MasterDataDB

| テーブル | 定義 |
|:--|:--|
| `dbo.master_data_entry` | [MasterDataDB/dbo.master_data_entry.md](MasterDataDB/dbo.master_data_entry.md) |
| `dbo.master_data_reference` | [MasterDataDB/dbo.master_data_reference.md](MasterDataDB/dbo.master_data_reference.md) |
| `dbo.master_data_seed_run` | [MasterDataDB/dbo.master_data_seed_run.md](MasterDataDB/dbo.master_data_seed_run.md) |
| `dbo.master_data_source` | [MasterDataDB/dbo.master_data_source.md](MasterDataDB/dbo.master_data_source.md) |

## HistoryDB

| テーブル | 定義 |
|:--|:--|
| `dbo.player_activity_*`（行動履歴テーブル群） | [HistoryDB/dbo.player_activity.md](HistoryDB/dbo.player_activity.md) |
| `dbo.user_history` | [HistoryDB/dbo.user_history.md](HistoryDB/dbo.user_history.md) |

## ManagementDB

| テーブル | 定義 |
|:--|:--|
| `dbo.builder_*`（建築チケットテーブル群） | [ManagementDB/dbo.builder.md](ManagementDB/dbo.builder.md) |
| `dbo.defense_*`（旧防衛戦テーブル定義） | [ManagementDB/dbo.defense.md](ManagementDB/dbo.defense.md) |
| `dbo.donation_*`（寄付・Discord 連携テーブル群） | [ManagementDB/dbo.donation.md](ManagementDB/dbo.donation.md) |
| `dbo.network_ban` | [ManagementDB/dbo.network_ban.md](ManagementDB/dbo.network_ban.md) |
| `dbo.network_management_audit` | [ManagementDB/dbo.network_management_audit.md](ManagementDB/dbo.network_management_audit.md) |
| `dbo.network_settings` | [ManagementDB/dbo.network_settings.md](ManagementDB/dbo.network_settings.md) |
| `dbo.player` | [ManagementDB/dbo.player.md](ManagementDB/dbo.player.md) |
| `dbo.player_admin_edit_audit` | [ManagementDB/dbo.player_admin_edit_audit.md](ManagementDB/dbo.player_admin_edit_audit.md) |
| `dbo.release_note` | [ManagementDB/dbo.release_note.md](ManagementDB/dbo.release_note.md) |
| `dbo.release_notification_outbox` | [ManagementDB/dbo.release_notification_outbox.md](ManagementDB/dbo.release_notification_outbox.md) |
| `dbo.schema_migration` | [ManagementDB/dbo.schema_migration.md](ManagementDB/dbo.schema_migration.md) |
| `dbo.web_credential` | [ManagementDB/dbo.web_credential.md](ManagementDB/dbo.web_credential.md) |
| `dbo.web_credential_login_attempt` | [ManagementDB/dbo.web_credential_login_attempt.md](ManagementDB/dbo.web_credential_login_attempt.md) |
| `dbo.web_login_challenge` | [ManagementDB/dbo.web_login_challenge.md](ManagementDB/dbo.web_login_challenge.md) |
| `dbo.web_trusted_browser` | [ManagementDB/dbo.web_trusted_browser.md](ManagementDB/dbo.web_trusted_browser.md) |

## WorldPlacementDB

| テーブル | 定義 |
|:--|:--|
| `dbo.world_placement_snapshot` | [WorldPlacementDB/dbo.world_placement_snapshot.md](WorldPlacementDB/dbo.world_placement_snapshot.md) |
