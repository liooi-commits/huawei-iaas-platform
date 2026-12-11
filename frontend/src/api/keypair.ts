import { request } from './request'

export interface KeyPairItem {
  id: number
  userId: number
  ownerUsername?: string
  name: string
  cloudKeypairName: string
  algorithm: 'RSA' | 'ED25519' | 'ECDSA' | string
  publicKey: string
  fingerprint: string
  boundEcsCount: number
  createdAt?: string
}

export interface KeyPairCreateResult {
  id: number
  userId: number
  name: string
  cloudKeypairName: string
  algorithm: string
  publicKey: string
  fingerprint: string
  privateKeyPem: string
  downloadFilename: string
  createdAt?: string
}

export interface KeyPairCreatePayload {
  name: string
}

export interface KeyPairImportPayload {
  name: string
  publicKey: string
}

export function fetchKeyPairsApi(params: { keyword?: string } = {}) {
  return request<KeyPairItem[]>({
    url: '/keypairs',
    method: 'GET',
    params
  })
}

export function createKeyPairApi(data: KeyPairCreatePayload) {
  return request<KeyPairCreateResult>({
    url: '/keypairs',
    method: 'POST',
    data
  })
}

export function importKeyPairApi(data: KeyPairImportPayload) {
  return request<KeyPairItem>({
    url: '/keypairs/import',
    method: 'POST',
    data
  })
}

export function deleteKeyPairApi(id: number) {
  return request<void>({
    url: `/keypairs/${id}`,
    method: 'DELETE'
  })
}

export function triggerPemDownload(pemContent: string, filename: string) {
  const blob = new Blob([pemContent], { type: 'application/x-pem-file;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  try {
    const link = document.createElement('a')
    link.href = url
    link.download = filename || 'keypair.pem'
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
  } finally {
    URL.revokeObjectURL(url)
  }
}
