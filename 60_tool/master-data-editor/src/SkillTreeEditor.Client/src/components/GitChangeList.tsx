import type { GitChange } from '../api/gitApi'

const kinds: Record<string, { mark: string; label: string; color: string }> = {
  A: { mark: '+', label: '追加', color: 'added' },
  '?': { mark: '?', label: '未追跡', color: 'added' },
  M: { mark: 'M', label: '変更', color: 'modified' },
  D: { mark: '−', label: '削除', color: 'deleted' },
  R: { mark: 'R', label: '名前変更', color: 'modified' },
  C: { mark: 'C', label: 'コピー', color: 'added' },
  T: { mark: 'T', label: '種類変更', color: 'modified' },
  U: { mark: '!', label: '競合', color: 'deleted' },
}

export function GitChangeList({ label, files, selectedPath, onSelect, staging, checkedPaths, onTogglePath, disabled }: {
  label: string
  files: GitChange[]
  selectedPath?: string
  onSelect: (path: string) => void
  staging?: { staged: boolean; onChange: (path: string) => void }
  checkedPaths?: string[]
  onTogglePath?: (path: string) => void
  disabled?: boolean
}) {
  return <section className="git-change-list" aria-label={label}>
    <h2 className="git-pane-heading">{label} <span className="git-count">{files.length}</span></h2>
    {files.length === 0 ? <p className="git-empty">ファイルはありません。</p> : <ul>
      {files.map(file => {
        const kind = kinds[file.kind] ?? { mark: file.kind, label: '変更', color: 'modified' }
        const stageLabel = staging?.staged ? 'ステージ解除' : 'ステージ'
        const lastSlash = file.path.lastIndexOf('/')
        const changeLabel = kind.label + ' ' + file.path + (file.originalPath ? '（変更前 ' + file.originalPath + '）' : '')
        return <li key={file.path} className="git-change-row" data-selected={file.path === selectedPath}>
          {onTogglePath && <input type="checkbox" aria-label={file.path + ' をコミット対象にする'}
            checked={checkedPaths?.includes(file.path) ?? false} disabled={disabled || Boolean(file.blockedReason)}
            title={file.blockedReason ?? undefined} onChange={() => onTogglePath(file.path)} />}
          <button type="button" className="git-file-button" aria-label={changeLabel}
            aria-pressed={file.path === selectedPath} onClick={() => onSelect(file.path)}>
            <span className={'git-file-mark ' + kind.color} aria-hidden="true" title={kind.label}>{kind.mark}</span>
            <span className="git-file-paths">
              <span title={file.path}>{file.path.slice(lastSlash + 1)}</span>
              {lastSlash >= 0 && <small title={file.path}>{file.path.slice(0, lastSlash)}</small>}
              {file.originalPath && <small title={file.originalPath}>旧 {file.originalPath}</small>}
              {file.blockedReason && <small className="git-blocked">{file.blockedReason}</small>}
            </span>
          </button>
          {staging && <button type="button" className="button compact git-stage-button"
            aria-label={file.path + ' を' + (staging.staged ? 'ステージから外す' : 'ステージする')}
            disabled={disabled || (!staging.staged && Boolean(file.blockedReason))}
            title={file.path + ' · ' + stageLabel} onClick={() => staging.onChange(file.path)}>{stageLabel}</button>}
        </li>
      })}
    </ul>}
  </section>
}
