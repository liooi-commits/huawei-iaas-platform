import { computed, onUnmounted, ref } from 'vue'
import { ElNotification } from 'element-plus'
import { fetchTaskDetailApi, fetchTaskListApi, type AsyncTask } from '@/api/task'

export interface UseTaskPollerOptions {
  intervalMs?: number
  onTaskSettled?: (task: AsyncTask) => void | Promise<void>
}

export function useTaskPoller(options: UseTaskPollerOptions = {}) {
  const intervalMs = options.intervalMs ?? 2000
  const taskMap = ref<Map<string, AsyncTask>>(new Map())
  const activeTasks = computed(() => Array.from(taskMap.value.values()))
  const activeCount = computed(() => taskMap.value.size)

  let timer: ReturnType<typeof setInterval> | null = null
  let inFlight = false

  function stopPolling() {
    if (timer !== null) {
      clearInterval(timer)
      timer = null
    }
  }

  function ensurePolling() {
    if (timer !== null || taskMap.value.size === 0) {
      return
    }
    timer = setInterval(() => {
      void pollOnce()
    }, intervalMs)
  }

  function actionLabel(action: string): string {
    switch (action?.toUpperCase()) {
      case 'CREATE':
        return '创建云主机'
      case 'DELETE':
        return '删除云主机'
      default:
        return action || '异步任务'
    }
  }

  function trackTask(taskId: string, initialMeta: Partial<AsyncTask> = {}) {
    if (!taskId) return
    const next = new Map(taskMap.value)
    const existing = next.get(taskId)
    next.set(taskId, {
      taskId,
      userId: initialMeta.userId ?? existing?.userId ?? 0,
      resourceType: initialMeta.resourceType ?? existing?.resourceType ?? 'ECS',
      resourceId: initialMeta.resourceId ?? existing?.resourceId,
      action: initialMeta.action ?? existing?.action ?? 'CREATE',
      status: initialMeta.status ?? existing?.status ?? 'PENDING',
      progress: initialMeta.progress ?? existing?.progress ?? 10,
      errorMsg: initialMeta.errorMsg ?? existing?.errorMsg,
      createdAt: initialMeta.createdAt ?? existing?.createdAt,
      updatedAt: initialMeta.updatedAt ?? existing?.updatedAt
    })
    taskMap.value = next
    ensurePolling()
  }

  async function pollOnce() {
    if (inFlight || taskMap.value.size === 0) {
      return
    }
    inFlight = true
    const ids = Array.from(taskMap.value.keys())
    const settledTasks: AsyncTask[] = []

    try {
      const results = await Promise.allSettled(ids.map((id) => fetchTaskDetailApi(id)))
      const next = new Map(taskMap.value)

      results.forEach((res, idx) => {
        const id = ids[idx]
        if (res.status === 'fulfilled') {
          const latest = res.value
          if (latest.status === 'SUCCESS' || latest.status === 'FAILED') {
            next.delete(id)
            settledTasks.push(latest)
          } else {
            next.set(id, latest)
          }
        }
      })

      taskMap.value = next
      if (next.size === 0) {
        stopPolling()
      }

      for (const task of settledTasks) {
        if (task.status === 'SUCCESS') {
          ElNotification.success({
            title: `${actionLabel(task.action)}完成`,
            message: `任务 ${task.taskId} 执行成功（资源 ID: ${task.resourceId ?? '-'}）`,
            duration: 3500
          })
        } else {
          ElNotification.error({
            title: `${actionLabel(task.action)}失败`,
            message: task.errorMsg || `任务 ${task.taskId} 执行失败`,
            duration: 5000
          })
        }
        await options.onTaskSettled?.(task)
      }
    } finally {
      inFlight = false
    }
  }

  async function resumePendingTasks() {
    try {
      const page = await fetchTaskListApi({ pageNum: 1, pageSize: 20 })
      const pending = (page.records || []).filter(
        (t) => t.status === 'PENDING' || t.status === 'RUNNING'
      )
      for (const t of pending) {
        trackTask(t.taskId, t)
      }
    } catch {
      // Ignore resume error when offline
    }
  }

  onUnmounted(() => {
    stopPolling()
  })

  return {
    activeTasks,
    activeCount,
    trackTask,
    pollOnce,
    resumePendingTasks,
    stopPolling
  }
}
