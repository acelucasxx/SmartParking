<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { get, patch, post } from '@/api/http'
import { AdminApiError } from '@/auth/errors'
import { ROLE_LABEL } from '@/auth/types'
import type { AdminRole } from '@/auth/types'
import { usePaged } from '@/composables/usePaged'
import type { Paged } from '@/devices/types'
import {
  type AdminAccount,
  ROLES,
  accountPatch,
  displayNameProblem,
  locked,
  usernameProblem,
} from '@/system/accounts'
import { useAuthStore } from '@/stores/auth'
import { formatDateTime } from '@/utils/format'

/** 账号与角色：新建、修改名称 / 角色 / 状态、重置密码；角色权限点只读展示 */
const SIZE = 20
const auth = useAuthStore()
const list = usePaged((page) => get<Paged<AdminAccount>>('/admin-users', { page, size: SIZE }))
const roles = ref<Array<{ code: AdminRole; name: string; permissions: string[] }>>([])

onMounted(async () => {
  void list.load(1)
  try {
    roles.value = await get('/roles')
  } catch {
    // 已提示
  }
})

/** 临时密码：只显示这一次 */
const temp = reactive({ show: false, username: '', password: '' })

// ------------------------------------------------------------ 新建

const create = reactive({
  show: false,
  username: '',
  displayName: '',
  role: 'OPS' as AdminRole,
  errors: {} as Record<string, string>,
  submitting: false,
})

function openCreate() {
  Object.assign(create, {
    show: true,
    username: '',
    displayName: '',
    role: 'OPS',
    errors: {},
    submitting: false,
  })
}

async function submitCreate() {
  if (create.submitting) return
  const errors: Record<string, string> = {}
  const u = usernameProblem(create.username)
  const n = displayNameProblem(create.displayName)
  if (u) errors.username = u
  if (n) errors.displayName = n
  create.errors = errors
  if (u || n) return
  create.submitting = true
  try {
    const created = await post<AdminAccount & { tempPassword: string }>(
      '/admin-users',
      {
        username: create.username.trim(),
        displayName: create.displayName.trim(),
        role: create.role,
      },
      { silent: true },
    )
    create.show = false
    Object.assign(temp, { show: true, username: created.username, password: created.tempPassword })
    void list.load(1)
  } catch (e) {
    if (e instanceof AdminApiError && e.code === 40030) create.errors = { username: e.message }
    else create.errors = { form: e instanceof AdminApiError ? e.message : '新建失败' }
  } finally {
    create.submitting = false
  }
}

// ------------------------------------------------------------ 修改

const edit = reactive({
  show: false,
  account: null as AdminAccount | null,
  displayName: '',
  role: 'OPS' as AdminRole,
  status: 'ACTIVE' as AdminAccount['status'],
  error: '',
  submitting: false,
})

function openEdit(a: AdminAccount) {
  Object.assign(edit, {
    show: true,
    account: a,
    displayName: a.displayName,
    role: a.role,
    status: a.status,
    error: '',
    submitting: false,
  })
}

async function submitEdit() {
  if (!edit.account || edit.submitting) return
  const built = accountPatch(edit.account, edit, auth.profile?.id)
  if (!built.ok) {
    edit.error = built.message
    return
  }
  if (!built.patch) {
    edit.show = false
    return
  }
  edit.submitting = true
  try {
    await patch(`/admin-users/${edit.account.id}`, built.patch, { silent: true })
    ElMessage.success(
      built.patch.status === 'DISABLED' ? '已停用，该账号的登录已全部失效' : '已保存',
    )
    edit.show = false
    void list.load(list.page.value)
  } catch (e) {
    edit.error = e instanceof AdminApiError ? e.message : '保存失败'
  } finally {
    edit.submitting = false
  }
}

// ------------------------------------------------------------ 重置密码

async function resetPassword(a: AdminAccount) {
  try {
    await ElMessageBox.confirm(
      `将为「${a.displayName}（${a.username}）」生成新的临时密码，同时解除锁定并让其全部登录失效；对方首次登录须修改密码。`,
      '重置密码',
      { confirmButtonText: '重置', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    const r = await post<{ tempPassword: string }>(`/admin-users/${a.id}/reset-password`)
    Object.assign(temp, { show: true, username: a.username, password: r.tempPassword })
    void list.load(list.page.value)
  } catch {
    // 已提示
  }
}

async function copyTemp() {
  try {
    await navigator.clipboard.writeText(temp.password)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('复制失败，请手动抄写')
  }
}

const now = () => Date.now()
</script>

<template>
  <div>
    <div class="bar">
      <span class="muted">新建账号与重置密码都会生成临时密码，只显示一次；首次登录须修改。</span>
      <el-button type="primary" size="small" @click="openCreate">新建账号</el-button>
    </div>
    <el-table v-loading="list.loading.value" :data="list.items.value" empty-text="没有账号">
      <el-table-column prop="username" label="用户名" min-width="120" />
      <el-table-column prop="displayName" label="名称" min-width="120" />
      <el-table-column label="角色" width="110">
        <template #default="{ row }">{{ ROLE_LABEL[row.role as AdminRole] ?? row.role }}</template>
      </el-table-column>
      <el-table-column label="状态" width="130">
        <template #default="{ row }">
          <el-tag v-if="row.status === 'DISABLED'" type="info" size="small">已停用</el-tag>
          <el-tag v-else-if="locked(row, now())" type="warning" size="small">锁定中</el-tag>
          <el-tag v-else type="success" size="small">正常</el-tag>
          <el-tag v-if="row.id === auth.profile?.id" size="small" class="me">我</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最近登录" width="150">
        <template #default="{ row }">{{ formatDateTime(row.lastLoginAt) }}</template>
      </el-table-column>
      <el-table-column label="创建时间" width="150">
        <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">修改</el-button>
          <el-button link type="warning" @click="resetPassword(row)">重置密码</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      class="pager"
      layout="total, prev, pager, next"
      :current-page="list.page.value"
      :page-size="SIZE"
      :total="list.total.value"
      hide-on-single-page
      @current-change="list.load"
    />

    <div class="section-title">角色与权限点</div>
    <el-table :data="roles" size="small">
      <el-table-column prop="name" label="角色" width="120" />
      <el-table-column label="权限点（控制菜单与按钮，服务端按接口另行校验）">
        <template #default="{ row }">
          <span v-if="row.permissions.includes('*')">全部</span>
          <el-tag
            v-for="p in row.permissions"
            v-else
            :key="p"
            size="small"
            type="info"
            class="perm"
            >{{ p }}</el-tag
          >
        </template>
      </el-table-column>
    </el-table>

    <!-- 新建 -->
    <el-dialog v-model="create.show" title="新建账号" width="440px" :close-on-click-modal="false">
      <el-form label-width="70px" @submit.prevent="submitCreate">
        <el-form-item label="用户名" required :error="create.errors.username">
          <el-input v-model="create.username" placeholder="小写字母开头，3–32 位" />
        </el-form-item>
        <el-form-item label="名称" required :error="create.errors.displayName">
          <el-input v-model="create.displayName" placeholder="如：运维小王" maxlength="32" />
        </el-form-item>
        <el-form-item label="角色" required>
          <el-select v-model="create.role">
            <el-option v-for="r in ROLES" :key="r" :label="ROLE_LABEL[r]" :value="r" />
          </el-select>
        </el-form-item>
      </el-form>
      <div v-if="create.errors.form" class="error">{{ create.errors.form }}</div>
      <template #footer>
        <el-button @click="create.show = false">取消</el-button>
        <el-button type="primary" :loading="create.submitting" @click="submitCreate"
          >新建</el-button
        >
      </template>
    </el-dialog>

    <!-- 修改 -->
    <el-dialog v-model="edit.show" title="修改账号" width="440px" :close-on-click-modal="false">
      <el-form v-if="edit.account" label-width="70px" @submit.prevent="submitEdit">
        <el-form-item label="用户名">{{ edit.account.username }}</el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="edit.displayName" maxlength="32" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="edit.role" :disabled="edit.account.id === auth.profile?.id">
            <el-option v-for="r in ROLES" :key="r" :label="ROLE_LABEL[r]" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="edit.status" :disabled="edit.account.id === auth.profile?.id">
            <el-radio value="ACTIVE">正常</el-radio>
            <el-radio value="DISABLED">停用</el-radio>
          </el-radio-group>
        </el-form-item>
        <div v-if="edit.account.id === auth.profile?.id" class="muted">
          不能修改自己的角色或停用自己。
        </div>
      </el-form>
      <div v-if="edit.error" class="error">{{ edit.error }}</div>
      <template #footer>
        <el-button @click="edit.show = false">取消</el-button>
        <el-button type="primary" :loading="edit.submitting" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 临时密码只显示一次 -->
    <el-dialog
      v-model="temp.show"
      title="临时密码"
      width="420px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <el-alert
        title="临时密码只显示这一次，请通过安全的渠道交给对方；对方首次登录须修改密码。"
        type="warning"
        :closable="false"
        show-icon
      />
      <div class="code">
        <div class="muted">用户名：{{ temp.username }}</div>
        <div class="code__value">{{ temp.password }}</div>
      </div>
      <template #footer>
        <el-button @click="copyTemp">复制</el-button>
        <el-button type="primary" @click="temp.show = false">我已记录</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.section-title {
  margin: 24px 0 8px;
  font-weight: 600;
}
.perm {
  margin: 2px 4px 2px 0;
}
.me {
  margin-left: 4px;
}
.pager {
  justify-content: flex-end;
  margin-top: 12px;
}
.code {
  margin-top: 16px;
  text-align: center;
}
.code__value {
  margin-top: 8px;
  font-family: Menlo, Consolas, monospace;
  font-size: 26px;
  font-weight: 600;
  letter-spacing: 2px;
}
.error {
  margin-top: 8px;
  color: var(--el-color-danger);
  font-size: 13px;
}
.muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
</style>
