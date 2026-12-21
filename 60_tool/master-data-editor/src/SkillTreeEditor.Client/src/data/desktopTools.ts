import type { ToolId, ToolJobId } from '../api/toolJobApi'

export const toolSpecs = {
  minestom: {
    label: 'Minestom Dev 更新',
    description: '選択中のワークスペースから Dev を更新します。',
    action: '実行',
    steps: ['選択した方法に従ってビルド・テスト、配布、または中断した配布の復旧を実行'],
  },
  '02': {
    label: 'Minestom Dev ホットスワップ',
    description: '起動中の Dev JVM で互換性のあるメソッド本体を差し替えます。',
    action: 'ホットスワップ',
    steps: ['ビルドとテストを実行', '稼働中の Dev で差し替え結果を確認'],
  },
  '03': {
    label: 'マスタ反映',
    description: '保存済みの Filebase を Dev 専用ディレクトリに同期し、Dev API でマスタを投入します。',
    action: '実行',
    steps: ['対象環境と停止・稼働条件を確認', 'Filebase の同期とマスタ投入', '再読込または Dev 起動・新世代確認', 'パッチ公開'],
  },
  'api-resourcepack-dev': {
    label: 'Dev API・リソースパック更新',
    description: 'APP-01 の開発用 API と Java・Bedrock のパックを更新し、リリース候補として保存します。',
    action: '配布を開始',
    steps: ['Dev の配置先・DB 設定を確認', 'API と両パックをビルドして配布', '成功後、選択した場合だけ DEV-01 のゲームを更新'],
  },
  '05': {
    label: 'Prod API・リソースパック配布',
    description: 'Dev で確認した保存済みの版を、再ビルドせず本番 API と両パックへ反映します。',
    action: '配布を開始',
    steps: ['確認済みの版と本番の配布先を確認', 'DB 移行を実行', 'API を一時停止して保存済みの版に更新'],
  },
  '06': {
    label: 'Web サイトのビルド・配布',
    description: '選択中のワークスペースから AstralRecord Web をビルドし、設定済みのサイトへ配布できます。',
    action: '実行',
    steps: ['ビルド元と成果物の出力先を確認', 'Release ビルドで成果物を生成', '配布を選んだ場合は対象サイトを更新'],
  },
  '09': {
    label: 'AstralArchitect',
    description: 'AI 建築用プラグインをテスト・ビルドし、設定済みのサーバーへ配置できます。',
    action: '実行',
    steps: ['JAR の出力先と配置先を確認', 'Maven でテストとビルドを実行', '配置を選んだ場合は JAR を更新'],
  },
  '12': {
    label: 'ネットワークビルド',
    description: 'Lobby・Velocity Proxy・Geyser Extension の JAR をビルドし、設定済みのサーバーへ配置できます。',
    action: '実行',
    steps: ['対象と実行方法（ビルドのみ／ビルドして配置）を確認', 'Maven で対象 Plugin をビルドして出力先へ生成', '配置を選んだ場合は各サーバーへハッシュ検証付きで配置'],
  },
  '16': {
    label: 'メンテナンス配布',
    description: 'ゲームとマスタは確認済みの版を、ワールドと配置は選択した Dev のデータを Prod に反映します。',
    action: '配布を開始',
    steps: ['移行対象と実行フロー・マスタ投入設定を確認', 'Dev から Prod へ安全に配置（必要に応じて配置 DB 同期）', 'フル実行時はマスタ投入・Prod 起動確認・パッチ公開まで実行'],
  },
} satisfies Record<ToolId, { label: string; description: string; action: string; steps: string[] }>

export const toolGroups: { label: string; area: string; ids: ToolId[] }[] = [
  { label: 'Dev　開発', area: 'dev', ids: ['minestom', '02', '03', 'api-resourcepack-dev'] },
  { label: 'Prod　本番', area: 'prod', ids: ['05', '16'] },
  { label: '共通', area: 'shared', ids: ['06', '12', '09'] },
]
export const toolIds: readonly ToolId[] = toolGroups.flatMap(group => group.ids)

export function toolJobLabel(id: ToolJobId | string) {
  if (id === 'world-map') return 'Dev の地図を更新'
  return (toolSpecs as Record<string, { label: string }>)[id]?.label ?? id
}
