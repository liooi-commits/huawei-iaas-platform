import { downloadBlob } from '@/api/request'

export async function downloadCsvFile(
  url: string,
  params: Record<string, unknown> | undefined,
  fallbackFilename: string
): Promise<void> {
  await downloadBlob(
    {
      url,
      method: 'GET',
      params
    },
    fallbackFilename
  )
}
