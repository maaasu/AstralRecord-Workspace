# dbo.equipment_nexus_operation テーブル定義

ネクサスの聖典の登録・解除・合成の冪等な再送に使用します。操作、インベントリ、装備個体、登録関係を同じトランザクションで確定します。

| カラム | 型 | 制約 |
|---|---|---|
| `operation_id` | `UNIQUEIDENTIFIER` | 主キー |
| `account_id` | `UNIQUEIDENTIFIER` | 所有者 UUID、`created_at` と複合索引 |
| `equipment_instance_id` | `UNIQUEIDENTIFIER` | 保持する聖典個体 UUID |
| `request_hash` | `NVARCHAR(64)` | SHA-256 |
| `result_payload_json` | `NVARCHAR(MAX)` | JSON、確定コード・対象インベントリ行・支払いの有無 |
| `created_at` | `DATETIME2(3)` | 確定日時 UTC |

合成オーブは通常所持品から消費します。遠隔アクセストークンが有効な場合、通常所持品に対象オーブがなければストレージから消費します。

再送・照会では確定済み業務結果に、照会時点の所有者向けの装備・インベントリを付加します。装備の廃棄後も照会結果を保持するため、台帳から装備個体への外部キーは設定しません。
