import { useCallback, useEffect, useLayoutEffect, useMemo, useState } from 'react'
import { nodeSkillIconId } from '../data/nodeEffectPresentation'
import { defaultFromSchema, SchemaForm } from './SchemaForm'
import { schemaForDocument } from '../state/schemaSelection'
import type { FieldSuggestionValue, JsonObject, JsonValue, LoadedSchema, NodeMaster } from '../types/editor'
import { MINECRAFT_MATERIAL_VERSION } from '../data/nodeFieldSuggestions'
import { Modal } from './Modal'

interface NodeEditorProps {
  node: JsonObject | NodeMaster
  schemas: LoadedSchema[]
  isNew: boolean
  saving: boolean
  errorMessage?: string
  onDirtyChange?: (dirty: boolean) => void
  onSave: (node: JsonObject) => Promise<void>
  onDuplicate?: (node: JsonObject) => void
  onDelete?: () => Promise<void>
  onCancel: () => void
  suggestionsByPath?: Readonly<Record<string, readonly FieldSuggestionValue[]>>
}

export function NodeEditor({ node, schemas, isNew, saving, errorMessage, onDirtyChange, onSave, onDuplicate, onDelete, onCancel, suggestionsByPath = {} }: NodeEditorProps) {
  const [draft, setDraft] = useState<JsonObject>(() => structuredClone(node))
  const [raw, setRaw] = useState(() => JSON.stringify(node, null, 2))
  const [mode, setMode] = useState<'form' | 'raw'>('form')
  const [parseError, setParseError] = useState('')
  const [invalidInputs, setInvalidInputs] = useState<Record<string, string>>({})
  const invalidNumbers = Object.keys(invalidInputs).length > 0
  const handleInvalid = useCallback((path: string, message: string | null) => setInvalidInputs((current) => {
    if (message) return current[path] === message ? current : { ...current, [path]: message }
    if (!Object.hasOwn(current, path)) return current
    const next = { ...current }; delete next[path]; return next
  }), [])
  const dirty = raw !== JSON.stringify(node, null, 2) || invalidNumbers
  useEffect(() => { onDirtyChange?.(dirty) }, [dirty, onDirtyChange])
  useEffect(() => () => onDirtyChange?.(false), [onDirtyChange])
  const requestClose = () => {
    if (dirty && !window.confirm('未保存のノード変更を破棄して閉じますか？')) return
    onCancel()
  }

  useLayoutEffect(() => {
    setDraft(structuredClone(node))
    setRaw(JSON.stringify(node, null, 2))
    setParseError('')
    setInvalidInputs({})
  }, [node])

  const title = isNew ? 'ノードを新規作成' : `${String(draft.name || '名称未設定')} #${String(draft.nodeId)}`
  const disabledPaths = useMemo(() => new Set(['/nodeId']), [])
  const selectedSchema = schemaForDocument(draft, schemas)
  const hasStatusChoice = Object.hasOwn(draft, 'statusChoice')
  const properties = selectedSchema?.content.properties as JsonObject | undefined
  const canEditStatusChoice = Boolean(properties?.statusChoice)
  const formSchema = selectedSchema && { ...selectedSchema.content, properties: { ...properties } }
  if (formSchema && !hasStatusChoice) delete formSchema.properties.statusChoice
  if (formSchema && hasStatusChoice && Array.isArray(draft.effects) && draft.effects.length === 0)
    delete formSchema.properties.effects

  const updateDraft = (value: JsonValue) => {
    if (value === null || typeof value !== 'object' || Array.isArray(value)) return
    const object = value as JsonObject
    setDraft(object)
    setRaw(JSON.stringify(object, null, 2))
    setParseError('')
  }

  const updateRaw = (value: string) => {
    setRaw(value)
    try {
      const parsed = JSON.parse(value) as unknown
      if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('JSONルートはオブジェクトである必要があります。')
      }
      setDraft(parsed as JsonObject)
      setParseError('')
    } catch (error) {
      setParseError(error instanceof SyntaxError
        ? 'JSONの構文が正しくありません。引用符・カンマ・括弧を確認してください。'
        : error instanceof Error ? error.message : 'JSONを読み取れませんでした。')
    }
  }

  const selectSchema = (fileName: string) => {
    const selected = schemas.find((schema) => schema.summary.fileName === fileName)
    if (!selected) return
    if (dirty && !window.confirm('スキーマを変更して現在のノード原稿を置き換えますか？')) return
    const generated = defaultFromSchema(selected.content)
    if (generated === null || typeof generated !== 'object' || Array.isArray(generated)) return
    const next: JsonObject = {
      ...generated,
      $schema: `../schemas/${selected.summary.fileName}`,
      nodeId: '',
    }
    delete next.statusChoice
    updateDraft(next)
  }

  const toggleStatusChoice = (enabled: boolean) => {
    const next = { ...draft }
    if (enabled) {
      next.statusChoice = {
        modifierType: 'FLAT', value: 1,
        options: [{ status: 'STRENGTH', icon: 'BLAZE_POWDER' }, { status: 'VITALITY', icon: 'OAK_SAPLING' }],
      }
      next.effects = []
    } else {
      delete next.statusChoice
    }
    updateDraft(next)
  }

  return (
    <Modal ariaLabel={title} className="node-editor" onClose={requestClose} closeDisabled={saving}>
        <header className="modal-header">
          <div>
            <span className="eyebrow">ノードマスター</span>
            <h2>{title}</h2>
            <p className="muted">nodeId: {isNew ? '保存時に自動採番（1000以上）' : String(draft.nodeId)}</p>
            <p className="muted">iconは入力中にMinecraft {MINECRAFT_MATERIAL_VERSION}のMaterial候補を表示します。</p>
          </div>
          <button className="icon-button" onClick={requestClose} aria-label="閉じる" disabled={saving}>×</button>
        </header>
        <div className="tab-row">
          <button className={mode === 'form' ? 'tab active' : 'tab'} disabled={saving || Boolean(parseError) || invalidNumbers} onClick={() => setMode('form')}>スキーマフォーム</button>
          <button className={mode === 'raw' ? 'tab active' : 'tab'} disabled={saving || invalidNumbers} onClick={() => setMode('raw')}>原稿 JSON</button>
        </div>
        <div className="modal-body">
          {errorMessage && <p className="error-message" role="alert">{errorMessage}</p>}
          {invalidNumbers && <p className="error-message" role="alert">数値の入力を修正してから保存・原稿の切替を行ってください。</p>}
          <fieldset className="material-node-form-lock" disabled={saving}>
          <label className="schema-field schema-selector">
            <span>JSON スキーマ<small>既存ノードは文書内の $schema から自動選択します。</small></span>
            <select
              value={selectedSchema?.summary.fileName ?? ''}
              disabled={!isNew || schemas.length === 0 || invalidNumbers}
              onChange={(event) => selectSchema(event.target.value)}
            >
              {!selectedSchema && <option value="">参照先Schemaが見つかりません</option>}
              {schemas.map((schema) => (
                <option key={schema.summary.fileName} value={schema.summary.fileName}>
                  {schema.summary.title ?? schema.summary.fileName}{schema.summary.isDefault ? '（既定）' : ''}
                </option>
              ))}
            </select>
          </label>
          {mode === 'form' && canEditStatusChoice && (
            <label>
              <input type="checkbox" checked={hasStatusChoice} disabled={invalidNumbers}
                onChange={(event) => toggleStatusChoice(event.target.checked)} />
              解放時に基本能力値を選ぶ（固定効果を置き換える）
            </label>
          )}
          {mode === 'form' && formSchema && (
            <SchemaForm
              key={JSON.stringify(node)}
              schema={formSchema}
              value={draft}
              onChange={updateDraft}
              disabledPaths={disabledPaths}
              suggestionsByPath={suggestionsByPath}
              skillId={nodeSkillIconId(draft.effects)}
              onInvalid={handleInvalid}
              navigationDisabled={invalidNumbers}
            />
          )}
          {mode === 'form' && !selectedSchema && (
            <p className="error-message">文書の $schema に対応するnode用JSON スキーマがありません。原稿 JSONで参照値を修正してください。</p>
          )}
          {mode === 'raw' && (
            <>
              <textarea
                className="raw-editor"
                value={raw}
                onChange={(event) => updateRaw(event.target.value)}
                spellCheck={false}
                aria-label="ノードJSON"
              />
              {parseError && <p className="error-message">{parseError}</p>}
            </>
          )}
          </fieldset>
        </div>
        <footer className="modal-footer">
          {!isNew && onDelete && (
            <button className="button danger" onClick={() => void onDelete()} disabled={saving}>削除</button>
          )}
          {!isNew && onDuplicate && (
            <button className="button subtle" onClick={() => onDuplicate(draft)} disabled={saving || Boolean(parseError) || invalidNumbers}>複製して新規作成</button>
          )}
          <span className="spacer" />
          <button className="button subtle" onClick={requestClose} disabled={saving}>キャンセル</button>
          <button className="button primary" onClick={() => void onSave(draft)} disabled={saving || Boolean(parseError) || invalidNumbers}>
            {saving ? '保存中…' : 'ノードを保存'}
          </button>
        </footer>
    </Modal>
  )
}
