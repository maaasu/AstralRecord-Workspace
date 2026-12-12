import { useId } from 'react'
import { type IncludeMode, type MaintenanceDistributionSelection, type NetworkTarget, type PluginTestMode, type RecoveryMode, type ToolId, type ToolSettings } from '../api/toolJobApi'
import { MaintenanceDistributionFields } from './MaintenanceDistributionFields'

const maintenanceScopes = {
  network: 'ネットワークのみ',
  normal: '通常配布',
  detailed: '配布先ごとに選ぶ',
} as const

export type MaintenanceScope = keyof typeof maintenanceScopes

export const defaultToolSettings: { [Id in ToolId]: Extract<ToolSettings, { toolId: Id }> } = {
  minestom: { toolId: 'minestom', minestomUpdateMode: 'Update' },
  '02': { toolId: '02' },
  '03': { toolId: '03', serverAlreadyRunning: false, recovery: 'Auto' },
  '05': { toolId: '05', runMinestomAfter05: false },
  '06': { toolId: '06', webMode: 'BuildOnly' },
  '01': { toolId: '01', pluginTestMode: 'All', recovery: 'Auto' },
  '09': { toolId: '09', architectMode: 'BuildOnly' },
  '12': { toolId: '12', networkTarget: 'All', skipTests: false },
  '16': { toolId: '16', worldCopy: 'Skip', networkPlugins: 'Skip', recovery: 'Auto' },
}

const deployReadiness = '配布設定で必要な入場制限、自動書き込み処理の停止、対象サーバーの準備を済ませてから実行してください。'

const pluginTestModes = {
  All: 'すべて実行',
  Selected: '対象を指定',
  Skip: '省略',
} satisfies Record<PluginTestMode, string>

const networkTargets = {
  All: 'すべて',
  Lobby: 'Lobby',
  Proxy: 'Velocity Proxy',
  Extension: 'Geyser Extension',
} satisfies Record<NetworkTarget, string>

const includeModes = {
  Skip: 'スキップ',
  Include: '設定済みの対象を含める',
} satisfies Record<IncludeMode, string>

function Choice<T extends string>({ label, value, choices, onChange }: {
  label: string; value: T; choices: Record<T, string>; onChange: (value: T) => void
}) {
  return <label className="tool-field"><span>{label}</span>
    <select aria-label={label} value={value} onChange={event => onChange(event.target.value as T)}>
      {Object.keys(choices).map(key => <option key={key} value={key}>{choices[key as T]}</option>)}
    </select>
  </label>
}

function RecoveryChoice({ value, onChange }: { value: RecoveryMode; onChange: (value: RecoveryMode) => void }) {
  return <Choice label="復旧方法" value={value} onChange={onChange} choices={{
    Auto: '通常実行 / 再開可能な処理を続行',
    Restart: '新しい実行としてやり直す',
    Restore: '配布前の状態に復旧する',
  }} />
}

function RestartChoice({ value, onChange }: {
  value: Exclude<RecoveryMode, 'Restore'>; onChange: (value: Exclude<RecoveryMode, 'Restore'>) => void
}) {
  return <Choice label="再開・復旧" value={value} onChange={onChange} choices={{
    Auto: '通常実行 / 再開可能な処理を続行',
    Restart: '新しい実行としてやり直す',
  }} />
}

export function ToolSettingsFields({ value, onChange, maintenanceScope, onMaintenanceScopeChange, maintenanceSelection, onMaintenanceSelectionChange }: {
  value: ToolSettings
  onChange: (value: ToolSettings) => void
  maintenanceScope: MaintenanceScope
  onMaintenanceScopeChange: (scope: MaintenanceScope) => void
  maintenanceSelection: MaintenanceDistributionSelection | null
  onMaintenanceSelectionChange: (selection: MaintenanceDistributionSelection | null) => void
}) {
  const distributionId = useId()
  switch (value.toolId) {
    case 'minestom':
      return <>
        <Choice label="実行方法" value={value.minestomUpdateMode}
          choices={{
            Update: '通常更新',
            KeepStopped: '停止状態を維持して配布',
            BuildOnly: 'ビルド・テストのみ',
            RecoverOnly: '中断した配布の復旧',
          }}
          onChange={minestomUpdateMode => onChange({ ...value, minestomUpdateMode })} />
        {value.minestomUpdateMode === 'KeepStopped' && <p className="tool-muted">配布前に停止中なら停止を維持し、無人で稼働中なら再起動します。</p>}
        <p className="tool-muted">{value.minestomUpdateMode === 'BuildOnly' ? 'この PC でビルドとテストを実行します。' : '配布・復旧は DEV-01 で行います。稼働中は Dev2 を起動した Windows セッションを使ってください。'}</p>
      </>
    case '02':
      return <p className="tool-muted">DEV-01 で Dev2 を起動した Windows セッションから実行してください。</p>
    case '05':
      return <>
        <label className="tool-checkbox">
          <input type="checkbox" checked={value.runMinestomAfter05}
            onChange={event => onChange({ ...value, runMinestomAfter05: event.target.checked })} />
          <span>配布成功後に 01 Minestom Dev2 更新を自動実行する</span>
        </label>
        <p className="tool-muted">
          {value.runMinestomAfter05
            ? '05 の配布が成功した場合のみ、続けて 01（ビルド・テスト・配布・起動/再起動）を DEV-01 で実行します。05 が失敗した場合は 01 を実行しません。'
            : 'Dev2 も更新する場合は、上のチェックをオンにするか、配布の成功を確認してから「01 Minestom Dev2 更新」を実行してください。'}
        </p>
      </>
    case '06':
      return <Choice label="実行方法" value={value.webMode}
        choices={{ BuildOnly: 'ビルドのみ', Deploy: 'ビルドして配布' }}
        onChange={webMode => onChange({ ...value, webMode })} />
    case '03':
      return <>
        <Choice label="Dev の稼働状態" value={value.serverAlreadyRunning ? 'running' : 'stopped'}
          choices={{ stopped: '配布設定の停止・起動手順を使用', running: 'Dev を稼働したまま反映' }}
          onChange={state => onChange({ ...value, serverAlreadyRunning: state === 'running', recovery: state === 'running' ? 'Auto' : value.recovery })} />
        {!value.serverAlreadyRunning && <RestartChoice value={value.recovery} onChange={recovery => onChange({ ...value, recovery })} />}
        <p className="tool-muted">{deployReadiness}</p>
      </>
    case '01':
      return <>
        <Choice label="Paper プラグインのテスト" value={value.pluginTestMode} choices={pluginTestModes}
          onChange={pluginTestMode => onChange({ ...value, pluginTestMode })} />
        {value.pluginTestMode === 'Selected' && <label className="tool-field"><span>対象テスト</span>
          <input value={value.pluginTests ?? ''} onChange={event => onChange({ ...value, pluginTests: event.target.value })} placeholder="ClassRepositoryTest" />
          <small>テストクラス名またはメソッドをカンマ区切りで指定します。* と ? も使えます。</small>
        </label>}
        <RestartChoice value={value.recovery} onChange={recovery => onChange({ ...value, recovery })} />
        <p className="tool-muted">{deployReadiness}</p>
      </>
    case '09':
      return <Choice label="実行方法" value={value.architectMode}
        choices={{ BuildOnly: 'ビルドのみ', Deploy: 'ビルドして配置' }}
        onChange={architectMode => onChange({ ...value, architectMode })} />
    case '12':
      return <>
        <Choice label="ビルド対象" value={value.networkTarget} choices={networkTargets} onChange={networkTarget => onChange({ ...value, networkTarget })} />
        <Choice label="テスト" value={value.skipTests ? 'skip' : 'run'} choices={{ run: '実行する', skip: '省略する' }}
          onChange={test => onChange({ ...value, skipTests: test === 'skip' })} />
      </>
    case '16':
      return <>
        <fieldset className="tool-distribution-scope">
          <legend>配布範囲</legend>
          <div className="tool-distribution-modes">
            {(Object.keys(maintenanceScopes) as MaintenanceScope[]).map(scope => <label key={scope}>
              <input type="radio" name={distributionId} value={scope} checked={maintenanceScope === scope}
                onChange={() => onMaintenanceScopeChange(scope)} />
              <span>{maintenanceScopes[scope]}</span>
            </label>)}
          </div>
        </fieldset>
        {maintenanceScope === 'normal' ? <div className="tool-distribution-groups">
          <Choice label="ワールドのコピー" value={value.worldCopy} choices={includeModes} onChange={worldCopy => onChange({ ...value, worldCopy })} />
          <Choice label="ネットワーク Plugin" value={value.networkPlugins} choices={includeModes} onChange={networkPlugins => onChange({ ...value, networkPlugins })} />
        </div> : <MaintenanceDistributionFields key={maintenanceScope} networkOnly={maintenanceScope === 'network'}
          worldCopy={value.worldCopy} networkPlugins={value.networkPlugins}
          selection={maintenanceSelection} onChange={onMaintenanceSelectionChange} />}
        <details className="tool-disclosure">
          <summary>再開・復旧</summary>
          <RecoveryChoice value={value.recovery} onChange={recovery => onChange({ ...value, recovery })} />
        </details>
      </>
  }
}
