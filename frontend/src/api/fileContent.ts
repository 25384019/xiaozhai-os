import { getAccessToken } from './http'

export async function readFileContent(fileId: string, signal?: AbortSignal) {
  const token = getAccessToken()
  const response = await fetch(`/api/v1/files/${encodeURIComponent(fileId)}/content`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    signal
  })
  if (!response.ok) throw new Error(`HTTP ${response.status}`)
  return response
}
