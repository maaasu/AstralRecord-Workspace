import { useCallback, useMemo, useState, type CSSProperties } from 'react'
import { gitApi, type GitCommitDetails, type GitHistoryScope } from '../api/gitApi'
import { GitChangeList } from './GitChangeList'
import { GitDiffPanel } from './GitDiffPanel'
import { buildGitGraph, type GitGraphRow, type GitGraphStroke } from './gitGraph'
import { useGitQuery } from './useGitQuery'

const historyBatch = 100
const historyLimit = 500
const rowHeight = 38
const rowCenter = rowHeight / 2
const laneWidth = 15
const laneX = (lane: number) => laneWidth * lane + 13
const graphColors = ['#8ab8eb', '#e5c07b', '#98c379', '#c9a3ed', '#56b6c2', '#e98b93', '#dfa273', '#b6d477']
const laneColor = (index: number) => graphColors[index % graphColors.length]
const isHeadRef = (ref: string) => ref === 'HEAD' || ref.startsWith('HEAD -> ')
const dateFormat = new Intl.DateTimeFormat('ja-JP', { dateStyle: 'short', timeStyle: 'short' })

function displayDate(iso: string) {
  const timestamp = Date.parse(iso)
  return Number.isNaN(timestamp) ? iso : dateFormat.format(timestamp)
}

function strokePath({ from, to, start, end }: GitGraphStroke) {
  const x1 = laneX(from)
  const x2 = laneX(to)
  const y1 = start === 'top' ? 0 : rowCenter
  const y2 = end === 'center' ? rowCenter : rowHeight
  const startPoint = 'M' + x1 + ',' + y1
  return x1 === x2 ? startPoint + 'V' + y2
    : startPoint + 'C' + x1 + ',' + (y1 + 9) + ' ' + x2 + ',' + (y2 - 9) + ' ' + x2 + ',' + y2
}

function GraphRow({ row, width, merge, head }: { row: GitGraphRow; width: number; merge: boolean; head: boolean }) {
  return <svg className="git-graph-row" width={width} height={rowHeight} aria-hidden="true">
    {row.strokes.map((stroke, index) => <path key={index} d={strokePath(stroke)} fill="none"
      stroke={laneColor(stroke.color)} strokeWidth={2} strokeDasharray={stroke.continues ? '3 2' : undefined} />)}
    {head && <circle cx={laneX(row.lane)} cy={rowCenter} r={7.5} fill="var(--surface-sidebar)" stroke={laneColor(row.color)} />}
    <circle cx={laneX(row.lane)} cy={rowCenter} r={merge ? 4.8 : 4} fill={laneColor(row.color)} />
    {merge && <circle cx={laneX(row.lane)} cy={rowCenter} r={2} fill="var(--surface-sidebar)" />}
  </svg>
}

function CommitDetail({ details, active, version }: { details: GitCommitDetails; active: boolean; version: number }) {
  const { commit, files, message } = details
  const [picked, setPicked] = useState<string>()
  const file = files.find(item => item.path === picked) ?? files[0]
  const [firstLine, ...otherLines] = message.split(/\r?\n/)
  const body = firstLine === commit.subject ? otherLines.join('\n').trim() : message.trim()
  return <section className="git-detail" aria-label="コミット詳細">
    <header className="git-commit-detail-heading">
      <h2>{commit.subject || '件名なし'}</h2>
      <dl>
        <div><dt>コミット</dt><dd><code>{commit.hash}</code></dd></div>
        <div><dt>作成者</dt><dd>{commit.author} · <time dateTime={commit.authoredAt}>{displayDate(commit.authoredAt)}</time></dd></div>
        {commit.parents.length > 0 && <div><dt>親コミット</dt><dd>{commit.parents.map(parent => <code key={parent} title={parent}>{parent.slice(0, 10)}</code>)}</dd></div>}
      </dl>
      {commit.refs.length > 0 && <div className="git-detail-refs" aria-label="ブランチとタグ">
        {commit.refs.map(ref => <span key={ref} className="git-ref" data-head={isHeadRef(ref)}>{ref}</span>)}
      </div>}
      {body && <p className="git-commit-body">{body}</p>}
    </header>
    <div className="git-split git-history-split">
      <GitChangeList label="変更ファイル" files={files} selectedPath={file?.path} onSelect={setPicked} />
      <GitDiffPanel target={file ? { source: 'commit', path: file.path, commit: commit.hash } : undefined} version={version} active={active} />
    </div>
  </section>
}

export function GitHistoryView({ active, version, head }: { active: boolean; version: number; head?: string | null }) {
  const [scope, setScope] = useState<GitHistoryScope>('all')
  const [limit, setLimit] = useState(historyBatch)
  const [pickedHash, setPickedHash] = useState<string>()
  const loadHistory = useCallback((signal: AbortSignal) => gitApi.history(scope, limit, signal), [scope, limit])
  const history = useGitQuery(loadHistory, version, active)
  const commits = history.value?.commits
  const selected = commits?.find(commit => commit.hash === pickedHash) ?? commits?.[0]
  const hash = selected?.hash
  const loadDetails = useCallback((signal: AbortSignal) => gitApi.details(hash!, signal), [hash])
  const details = useGitQuery(loadDetails, version, active && Boolean(hash))
  const graph = useMemo(() => buildGitGraph(commits ?? []), [commits])
  const graphWidth = Math.max(60, laneX(graph.laneCount - 1) + 13)

  return <div className="git-view git-history-view">
    <div className="git-history-controls">
      <label>表示範囲 <select value={scope} onChange={event => {
        setScope(event.target.value as GitHistoryScope)
        setLimit(historyBatch)
      }}>
        <option value="all">すべてのブランチ</option>
        <option value="current">現在のブランチ</option>
      </select></label>
      {graph.hasBoundary && <span className="git-graph-boundary">破線は表示範囲外の親コミット</span>}
    </div>
    {history.loading && <p className="git-empty" role="status">コミット履歴を読み込んでいます…</p>}
    {history.error && <p className="git-notice git-error" role="alert">{history.error}</p>}
    {commits?.length === 0 && <p className="git-empty">コミット履歴はありません。</p>}
    {commits && commits.length > 0 && <section className="git-history-log" aria-label="コミットグラフ"
      style={{ '--git-graph-width': graphWidth + 'px', '--git-graph-row-height': rowHeight + 'px' } as CSSProperties}>
      <div className="git-history-scroll">
        <div className="git-history-columns git-history-list-heading" aria-hidden="true">
          <span>グラフ</span><span>コミット</span><span>作成者</span><span>日時</span><span>ID</span>
        </div>
        <ul>
          {commits.map((commit, index) => {
            const isHead = commit.hash === head || commit.refs.some(isHeadRef)
            return <li key={commit.hash}><button type="button" className="git-history-columns git-history-row"
              aria-pressed={commit.hash === hash} onClick={() => setPickedHash(commit.hash)}>
              <GraphRow row={graph.rows[index]} width={graphWidth} merge={commit.parents.length > 1} head={isHead} />
              <span className="git-commit-subject">
                <span title={commit.subject}>{commit.subject || '件名なし'}</span>
                {commit.refs.length > 0 && <span className="git-row-refs" title={commit.refs.join(' · ')}>
                  <span className="git-ref" data-head={isHead}>{commit.refs.find(isHeadRef) ?? commit.refs[0]}</span>
                  {commit.refs.length > 1 && <small>＋{commit.refs.length - 1}</small>}
                </span>}
              </span>
              <span title={commit.author}>{commit.author}</span>
              <time dateTime={commit.authoredAt}>{displayDate(commit.authoredAt)}</time>
              <code title={commit.hash}>{commit.hash.slice(0, 8)}</code>
            </button></li>
          })}
        </ul>
      </div>
      {history.value?.hasMore && <footer className="git-history-footer">
        {limit < historyLimit
          ? <button type="button" className="button compact" onClick={() => setLimit(current => current + historyBatch)}>さらに表示</button>
          : <span>表示上限の {historyLimit} 件に達しました。</span>}
      </footer>}
    </section>}
    {details.loading && <p className="git-empty" role="status">コミット詳細を読み込んでいます…</p>}
    {details.error && <p className="git-notice git-error" role="alert">{details.error}</p>}
    {details.value && <CommitDetail key={details.value.commit.hash} details={details.value} version={version} active={active} />}
  </div>
}
