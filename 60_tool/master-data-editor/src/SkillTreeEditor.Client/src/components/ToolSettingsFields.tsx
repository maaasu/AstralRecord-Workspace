import {
  type MaintenanceDistributionOptions,
  type MaintenanceDistributionSelection,
  type MaintenanceSeedMode,
  type MaintenanceWorkflowMode,
  type NetworkTarget,
  type RecoveryMode,
  type ToolId,
  type ToolSettings,
} from '../api/toolJobApi'
import { MaintenanceDistributionFields, type MaintenanceSavedOptions } from './MaintenanceDistributionFields'

export const defaultToolSettings: { [Id in ToolId]: Extract<ToolSettings, { toolId: Id }> } = {
  minestom: { toolId: 'minestom', minestomUpdateMode: 'Update' },
  '02': { toolId: '02' },
  '03': { toolId: '03', serverAlreadyRunning: false, recovery: 'Auto' },
  '05': { toolId: '05' },
  'api-resourcepack-dev': { toolId: 'api-resourcepack-dev', runMinestomAfter05: false },
  '06': { toolId: '06', webMode: 'BuildOnly' },
  '09': { toolId: '09', architectMode: 'BuildOnly' },
  '12': { toolId: '12', networkTarget: 'All', networkMode: 'BuildOnly', skipTests: false },
  '16': { toolId: '16', seedMasterData: 'Config', workflowMode: 'Full', recovery: 'Auto' },
}

const deployReadiness = '配布設定で必要な入場制限、自動書き込み処理の停止、対象サーバーの準備を済ませてから実行してください。'

const networkTargets = {
  All: 'すべて',
  Lobby: 'Lobby',
  Proxy: 'Velocity Proxy',
  Extension: 'Geyser Extension',
} satisfies Record<NetworkTarget, string>

const workflowModes = {
  Full: 'フル実行（配布 → マスタ投入 → Prod 起動確認 → パッチ公開）',
  DeployOnly: '配布のみ（ファイル・配置 DB 同期のみ、起動確認・パッチ公開を省略）',
} satisfies Record<MaintenanceWorkflowMode, string>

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

export function ToolSettingsFields({
  value,
  onChange,
  maintenanceSelection,
  onMaintenanceSelectionChange,
  maintenanceCatalog,
  onMaintenanceCatalogLoaded,
  onApplyMaintenanceSavedOptions,
}: {
  value: ToolSettings
  onChange: (value: ToolSettings) => void
  maintenanceSelection: MaintenanceDistributionSelection | null
  onMaintenanceSelectionChange: (selection: MaintenanceDistributionSelection | null) => void
  maintenanceCatalog?: MaintenanceDistributionOptions
  onMaintenanceCatalogLoaded?: (catalog: MaintenanceDistributionOptions) => void
  onApplyMaintenanceSavedOptions?: (options: MaintenanceSavedOptions) => void
}) {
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
          onChange={minestomUpdateMode => onChange({ toolId: 'minestom', minestomUpdateMode,
            ...((minestomUpdateMode === 'Update' || minestomUpdateMode === 'KeepStopped') && value.skipCompanionSync && { skipCompanionSync: true }) })} />
        {(value.minestomUpdateMode === 'Update' || value.minestomUpdateMode === 'KeepStopped') && <>
          <label className="tool-checkbox"><input type="checkbox" checked={!value.skipCompanionSync}
            onChange={event => onChange({ ...value, skipCompanionSync: !event.target.checked })} />
            <span>差分がある Dev API・リソースパックも同期する</span></label>
          <p className="tool-muted">{value.skipCompanionSync ? 'ゲーム本体・スクリプト・辞書を更新します。API やパックの互換性を確認してください。'
            : 'ゲームの配布前に同期します。API 更新時は一時停止が発生します。マスタの投入は別操作です。'}</p>
        </>}
        {value.minestomUpdateMode === 'KeepStopped' && <p className="tool-muted">配布前に停止中なら停止を維持し、無人で稼働中なら再起動します。</p>}
        <p className="tool-muted">{value.minestomUpdateMode === 'BuildOnly' ? 'この PC でビルドとテストを実行します。' : '配布・復旧は DEV-01 で行います。稼働中は Dev を起動した Windows セッションを使ってください。'}</p>
      </>
    case '02':
      return <p className="tool-muted">DEV-01 で Dev を起動した Windows セッションから実行してください。</p>
    case '05':
      return <p className="tool-muted">対象は Prod API と両パックです。Dev のゲームは更新しません。</p>
    case 'api-resourcepack-dev':
      return <>
        <label className="tool-checkbox">
          <input type="checkbox" checked={value.runMinestomAfter05}
            onChange={event => onChange({ ...value, runMinestomAfter05: event.target.checked })} />
          <span>配布成功後に Minestom Dev 更新を自動実行する</span>
        </label>
        <p className="tool-muted">
          {value.runMinestomAfter05
            ? 'API・リソースパック配布が成功した場合のみ、続けて Minestom Dev 更新（ビルド・テスト・配布・起動/再起動）を DEV-01 で実行します。失敗時は実行しません。'
            : 'Dev API と両パックのみ更新します。ゲームは再起動しません。'}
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
    case '09':
      return <Choice label="実行方法" value={value.architectMode}
        choices={{ BuildOnly: 'ビルドのみ', Deploy: 'ビルドして配置' }}
        onChange={architectMode => onChange({ ...value, architectMode })} />
    case '12':
      return <>
        <Choice label="実行方法" value={value.networkMode}
          choices={{ BuildOnly: 'ビルドのみ', Deploy: 'ビルドして配置' }}
          onChange={networkMode => onChange({ ...value, networkMode })} />
        <Choice label="ビルド対象" value={value.networkTarget} choices={networkTargets} onChange={networkTarget => onChange({ ...value, networkTarget })} />
        <Choice label="テスト" value={value.skipTests ? 'skip' : 'run'} choices={{ run: '実行する', skip: '省略する' }}
          onChange={test => onChange({ ...value, skipTests: test === 'skip' })} />
        {value.networkMode === 'Deploy' && <p className="tool-muted">ビルド成功後に設定済みサーバー（Lobby / Velocity Proxy / Geyser Extension）へ配置します。サーバーの停止・再起動は手動で行ってください。</p>}
      </>
    case '16': {
      const seedDefaultLabel = maintenanceCatalog?.defaultSeedMasterData === undefined
        ? '設定ファイルに従う'
        : `設定ファイルに従う（現在: ${maintenanceCatalog.defaultSeedMasterData ? '実行する' : '省略する'}）`
      const seedModes: Record<MaintenanceSeedMode, string> = {
        Config: seedDefaultLabel,
        Enable: '実行する',
        Disable: '省略する',
      }
      return <>
        <MaintenanceDistributionFields
          selection={maintenanceSelection}
          onChange={onMaintenanceSelectionChange}
          onCatalogLoaded={onMaintenanceCatalogLoaded}
          onApplySavedOptions={onApplyMaintenanceSavedOptions}
        />
        <div className="tool-distribution-groups">
          <Choice label="実行フロー" value={value.workflowMode} choices={workflowModes}
            onChange={workflowMode => onChange({
              ...value,
              workflowMode,
              seedMasterData: workflowMode === 'DeployOnly' ? 'Config' : value.seedMasterData,
            })} />
          {value.workflowMode === 'Full' && <Choice label="マスタ投入 (seed)" value={value.seedMasterData} choices={seedModes}
            onChange={seedMasterData => onChange({ ...value, seedMasterData })} />}
        </div>
        <details className="tool-disclosure">
          <summary>再開・復旧</summary>
          <RecoveryChoice value={value.recovery} onChange={recovery => onChange({ ...value, recovery })} />
        </details>
      </>
    }
  }
}
