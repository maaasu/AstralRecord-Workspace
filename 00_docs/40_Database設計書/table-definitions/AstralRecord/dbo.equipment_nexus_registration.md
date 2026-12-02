# dbo.equipment_nexus_registration テーブル定義

ネクサスの聖典に登録中の通常スキルブックを装備個体のまま保管します。登録時に通常インベントリから取り除き、解除時は空きスロットへ同じ個体を返します。

| カラム | 型 | 制約 |
|---|---|---|
| `book_instance_id` | `UNIQUEIDENTIFIER` | 主キー、`equipment_instance` 外部キー |
| `nexus_instance_id` | `UNIQUEIDENTIFIER` | `equipment_instance` 外部キー |
| `position` | `INT` | 0～2、同じ聖典内で一意 |

API は両個体の所有者が等しく、登録数が聖典個体の起源数以内であることを確認します。登録中は通常本を装備・移動・廃棄できず、登録を持つ聖典は廃棄・取引・出品できません。キャラクター複製では両個体と対応関係を複製し、キャラクター削除では登録関係を削除します。
