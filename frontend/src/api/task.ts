import { request, type PageResult } from './request'

export type AsyncTaskStatus = 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED'

export interface AsyncTask {
  taskId: string
  userId: number
  resourceType: string
  resourceId?: number
  action: string
  cloudJobId?: string
  status: AsyncTaskStatus | string
  progress: number
  errorMsg?: string
  createdAt?: string
  updatedAt?: string
}

export interface TaskListQuery {
  pageNum?: number
  pageSize?: number
  resourceType?: string
  status?: string
}

export function fetchTaskDetailApi(taskId: string) {
  return request<AsyncTask>({
    url: `/tasks/${taskId}`,
    method: 'GET'
  })
}

export function fetchTaskListApi(params: TaskListQuery) {
  return request<PageResult<AsyncTask>>({
    url: '/tasks',
    method: 'GET',
    params
  })
}
