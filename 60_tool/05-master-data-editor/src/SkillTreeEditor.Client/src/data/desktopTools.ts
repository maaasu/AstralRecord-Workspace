import type { ToolId, ToolJobId } from '../api/toolJobApi'

export const toolSpecs = {
  minestom: {
    label: 'Minestom Dev2 更新',
    description: '選択中のワークスペースから Dev2 を更新します。',
    action: '実行',
    steps: ['選択した方法に従ってビルド・テスト、配布、または中断した配布の復旧を実行'],
  },
  '02': {
    label: 'Minestom Dev2 ホットスワップ',
    description: '起動中の Dev2 JVM で互換性のあるメソッド本体を差し替えます。',
    action: 'ホットスワップ',
    steps: ['ビルドとテストを実行', '稼働中の Dev2 で差し替え結果を確認'],
  },
  '03': {
    label: 'マスタ反映',
    description: '保存済みの Filebase を同期し、マスタを再読込してパッチを公開します。',
    action: '実行',
    steps: ['対象環境と停止・稼働条件を確認', 'Filebase の同期とマスタ投入', '再読込または Dev 起動・新世代確認', 'パッチ公開'],
  },
  '05': {
    label: 'API・リソースパック配布',
    description: '選択中のワークスペースから API と Java 版・Bedrock 版のリソースパックを配布します。',
    action: '配布を開始',
    steps: ['配布先と共有 API への影響を確認', 'API と両版のパックをビルド', 'DB マイグレーション後に API を更新'],
  },
  '06': {
    label: 'Web サイトのビルド・配布',
    description: '選択中のワークスペースから AstralRecord Web をビルドし、設定済みのサイトへ配布できます。',
    action: '実行',
    steps: ['ビルド元と成果物の出力先を確認', 'Release ビルドで成果物を生成', '配布を選んだ場合は対象サイトを更新'],
  },
  '01': {
    label: '旧 Paper Dev 更新',
    description: '旧環境の移行・互換確認用です。配布設定に従って Paper プラグイン、API、Web、Filebase を更新します。',
    action: '実行',
    steps: ['配布設定と Dev の状態を確認', 'ビルドと検証', '設定された成果物の配布・データ更新', 'Dev 起動確認とパッチ公開'],
  },
  '09': {
    label: 'AstralArchitect',
    description: 'AI 建築用プラグインをテスト・ビルドし、設定済みのサーバーへ配置できます。',
    action: '実行',
    steps: ['JAR の出力先と配置先を確認', 'Maven でテストとビルドを実行', '配置を選んだ場合は JAR を更新'],
  },
  '12': {
    label: 'ネットワークビルド',
    description: 'Lobby・Velocity Proxy・Geyser Extension の JAR をビルドします。',
    action: '実行',
    steps: ['対象とビルド環境を確認', 'Maven で対象 Plugin をビルド', 'JAR を出力先へコピー'],
  },
  '16': {
    label: 'メンテナンス配布',
    description: 'Dev / Build の成果物を配布設定で指定されたサーバーへ配布します。',
    action: '配布を開始',
    steps: ['配布経路と停止条件を確認', 'JAR・配置データなどを配布', '対象サーバーの起動・新世代を確認', 'パッチ公開'],
  },
} satisfies Record<ToolId, { label: string; description: string; action: string; steps: string[] }>

export const toolIds: readonly ToolId[] = ['minestom', '02', '03', '05', '06', '09', '12', '16', '01']

export function toolNumber(id: ToolId) {
  return id === 'minestom' ? '01' : id
}

export function toolJobLabel(id: ToolJobId) {
  return id === 'world-map' ? 'Dev の地図を更新' : toolSpecs[id].label
}
