import { useRef, useState } from 'react'
import { isAndroidEditor } from '../androidEditor'
import { Modal } from './Modal'

export function AndroidTextCopy({ title, label, text, onClose }: {
  title: string
  label: string
  text: string
  onClose: () => void
}) {
  const input = useRef<HTMLTextAreaElement>(null)
  const [message, setMessage] = useState('')
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
      setMessage(`${label}をコピーしました。`)
    } catch {
      input.current?.focus()
      input.current?.select()
      setMessage(`${label}を選択しました。端末のコピー操作でコピーできます。`)
    }
  }
  return <Modal className="android-draft-copy" ariaLabel={title} onClose={onClose}>
    <header className="modal-header"><h2>{title}</h2><button type="button" className="button" onClick={onClose}>閉じる</button></header>
    <div className="modal-body"><textarea ref={input} className="master-raw" aria-label={`コピー用の${label}`} readOnly value={text} /></div>
    <footer className="modal-footer"><span role="status">{message}</span><button type="button" className="button primary" onClick={() => void copy()}>{label}をコピー</button></footer>
  </Modal>
}

export function useAndroidTextExport() {
  const [file, setFile] = useState<{ title: string; label: string; text: string }>()
  return {
    copyOnAndroid(title: string, label: string, text: string) {
      if (!isAndroidEditor()) return false
      setFile({ title, label, text })
      return true
    },
    copyDialog: file && <AndroidTextCopy {...file} onClose={() => setFile(undefined)} />,
  }
}
