# dbo.account_guide_completion_reward

ガイド達成報酬の配信済み記録。アカウントとガイドの組み合わせごとに一度だけ作成する。ガイド手順の達成記録とは独立している。

| 列 | 型 | NULL | 説明 |
|:--|:--|:--|:--|
| `account_id` | UNIQUEIDENTIFIER | 不可 | `dbo.account.uuid`、複合主キーの先頭列 |
| `guide_id` | NVARCHAR(100) | 不可 | ガイドのマスターID、複合主キーの2列目。旧版との移行期間に備え既定値は `beginner_onboarding` |
| `mail_id` | NVARCHAR(128) | 可 | 通常受取時は同一トランザクションで作成した `dbo.player_mail_delivery.mail_id`。複製元から受取済み状態を継承した場合は NULL |
| `claimed_at` | DATETIME2(3) | 不可 | 配信確定日時 |
| `claimed_by` | UNIQUEIDENTIFIER | 不可 | 操作したユーザー UUID |
| `inherited_from_account_id` | UNIQUEIDENTIFIER | 可 | 複製による継承元アカウント UUID。通常受取時は NULL |

通常受取の `mail_id` は一意。メールと記録は同一ゲーム DB トランザクションで書き込む。アカウント複製時は複製元と上書き先の受取済みガイドを新アカウントへ継承する。両方に同じガイドがある場合は複製元の記録を使う。継承する行の `mail_id` は NULL とし、再配信を防ぐ。削除済みアカウントの記録も監査と再送抑止のため保持する。

旧版からの移行では既存の記録に第1章のIDを設定する。既存のメールIDは引き続き使う。第2章以降で報酬を有効にする前に、APIをガイド別の受取記録に対応した版へ更新する。
