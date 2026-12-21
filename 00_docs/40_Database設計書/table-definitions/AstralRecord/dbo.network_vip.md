# dbo.network_vip

本番 AstralRecord の読み取り専用ビュー。本人 UUID と、本番で選択中の本人所有アカウントの DONER・ASTRALDER 有効期限だけを返します。削除済み利用者と削除済みアカウントは除外します。

Dev API は Management 接続からこのビューを SELECT して入場時の VIP を判定します。Dev の特典テストは Dev のゲーム内で完結し、共通の参加資格には影響しません。
