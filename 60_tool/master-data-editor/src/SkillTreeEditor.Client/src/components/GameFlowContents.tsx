import { refId, refKind, type GameFlowContentGroup } from '../data/gameFlow'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { flowReferenceCopyTarget, type FlowCopyContextMenu, type ResolvedRef } from './GameFlowContextMenu'
import { ReferenceIcon } from './MasterReferenceCollection'
import { MinecraftIcon } from './MinecraftIcon'
import { MinecraftText } from './MinecraftText'

export const lootIcons: Readonly<Record<string, string>> = { loot_table: 'CHEST', loot_pool: 'BUNDLE' }

export function FlowReferenceIcon({ kind, resolved }: { kind: string; resolved?: ResolvedRef }) {
  const material = resolved?.icon ?? lootIcons[kind]
  if (!resolved?.file?.icon && !resolved?.file?.iconModel && material) return <MinecraftIcon icon={material} skillId={kind === 'skill' ? resolved?.file?.id : undefined} />
  return <ReferenceIcon file={resolved?.file} kind={kind} />
}

interface ContentActions {
  target: (ref: string) => string | undefined
  onSelect: (id: string) => void
  onAdd: (ref: string, id?: string) => void
  canAdd: (id?: string) => boolean
  onOpenMaster: (path: string) => void
  copyContextMenu?: FlowCopyContextMenu
}

export function GameFlowContents({ groups, resolve, actions }: {
  groups: readonly GameFlowContentGroup[]
  resolve?: (ref: string) => ResolvedRef | undefined
  actions?: ContentActions
}) {
  if (!groups.length) return null
  let remaining = actions ? Infinity : 10
  const total = groups.reduce((sum, group) => sum + group.entries.length, 0)
  return <section className={`game-flow-contents ${actions ? 'full' : 'preview'}`} aria-label="中身">
    <strong>中身</strong>
    <div className="game-flow-content-list">
      {groups.map((group, groupIndex) => {
        if (remaining <= 0 && group.entries.length > 0) return null
        const entries = group.entries.slice(0, remaining)
        remaining -= entries.length
        const source = group.source ? resolve?.(group.source) : undefined
        const path = source?.file?.path
        return <div className="game-flow-content-group" key={groupIndex}>
          <div className="game-flow-content-heading">
            <span><MinecraftText value={group.title} /></span>
            {actions && group.source && <span className="game-flow-content-source">
              <FlowReferenceIcon kind={refKind(group.source)} resolved={source} />
              {/* 名前のないプールは見出しに設計名を出しているので、IDの重複表示は避ける。 */}
              {source?.name && source.name !== refId(group.source) && <MinecraftText value={source.name} />}
              {path && <button type="button" className="button compact" onClick={() => actions.onOpenMaster(path)}>開く ↗</button>}
            </span>}
          </div>
          {group.note && <div className="game-flow-content-note"><MinecraftText value={group.note} /></div>}
          {entries.length > 0 && <ul>{entries.map((entry, index) => {
            const resolved = resolve?.(entry.ref)
            const name = resolved?.name ?? entry.ref
            const plainName = stripMinecraftFormatting(name).trim()
            const id = actions?.target(entry.ref)
            const amount = entry.amount && /^\d[\d,]*(?:~\d[\d,]*)?$/.test(entry.amount) ? '×' + entry.amount : entry.amount
            const rate = entry.rate
            const identity = <>
              <FlowReferenceIcon kind={refKind(entry.ref)} resolved={resolved} />
              <span className="game-flow-content-name"><MinecraftText value={name} /></span>
              {amount && <span className="game-flow-content-amount">{amount}</span>}
            </>
            return <li className="game-flow-content-entry" key={index} data-target={id ? 'true' : undefined}
              onClick={actions && id ? () => actions.onSelect(id) : undefined}
              onContextMenu={actions?.copyContextMenu?.(flowReferenceCopyTarget(entry.ref, resolved), '中身')}>
              {actions && id ? <button className="game-flow-content-identity" type="button"
                aria-label={`図の${plainName}へ移動`}>{identity}</button>
                : <div className="game-flow-content-identity">{identity}</div>}
              <span className="game-flow-content-rate">
                <span className="game-flow-chip">{rate == null ? '確定' : `${rate}%`}</span>
                {actions && rate != null && <span className="game-flow-content-rate-track" aria-hidden="true">
                  <span style={{ width: `${Math.max(0, Math.min(rate, 100))}%` }} />
                </span>}
              </span>
              {actions && <button type="button" className="button compact game-flow-content-add"
                aria-label={`${plainName}を配置してつなぐ`} disabled={!actions.canAdd(id)}
                onClick={event => { event.stopPropagation(); actions.onAdd(entry.ref, id) }}>＋</button>}
              {actions && Boolean(entry.notes?.length) && <div className="game-flow-content-notes">
                {entry.notes?.map((note, noteIndex) => <span className="game-flow-chip" key={noteIndex}><MinecraftText value={note} /></span>)}
              </div>}
            </li>
          })}</ul>}
        </div>
      })}
      {!actions && total > 10 && <div className="game-flow-content-note">ほか {total - 10} 件（クリックでプロパティに全件表示）</div>}
    </div>
  </section>
}
