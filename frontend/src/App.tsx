import { useEffect, useState } from 'react'
import { checkHealth } from './health/checkHealth'

const messages = {
  checking: 'Checking backend connection…',
  reachable: 'Backend reachable.',
  unavailable: 'Backend unavailable. Start the backend, then reload this page.',
}

export function App() {
  const [status, setStatus] = useState<keyof typeof messages>('checking')

  useEffect(() => {
    const controller = new AbortController()

    void checkHealth(controller.signal).then(
      () => {
        if (!controller.signal.aborted) setStatus('reachable')
      },
      () => {
        if (!controller.signal.aborted) setStatus('unavailable')
      },
    )

    return () => controller.abort()
  }, [])

  return (
    <main>
      <h1>HomeCloud</h1>
      <p role="status">{messages[status]}</p>
    </main>
  )
}
