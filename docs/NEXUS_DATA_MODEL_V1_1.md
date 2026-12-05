# NEXUS V1.1 — 订阅与订单数据结构草案

> 状态：设计稿，尚未部署到 Supabase。本文中的字段和状态是拟议方案，不代表已有真实用户、订单、支付或订阅数据。

## 1. 本阶段范围

本阶段只定义合法通用数字服务的账户、套餐、订阅和订单管理。暂不实现真实支付、自动扣款、服务交付或网络接入能力。任何真实经营、支付、个人信息处理及网络接入业务，启用前必须先核实适用资质、法律要求和服务商授权。

## 2. 数据关系

- 一个认证用户对应一条 `profiles` 资料记录。
- 一个套餐 `plans` 可以被多个订单引用。
- 一个用户可以有多个订单 `orders`。
- 一个已确认生效的订单可以关联一条订阅 `subscriptions`。
- 管理操作写入 `admin_audit_logs`，用于追踪后台人工变更。

关系：`auth.users → profiles`；`plans → orders → subscriptions`；`profiles → orders/subscriptions`。

## 3. 建议表结构

### profiles（已有表，先保留）

现有基础字段预计为 `id uuid`，关联 `auth.users(id)`。后续只在确认现有结构后再扩展，不覆盖现有数据。

### plans

| 字段 | 类型 | 说明 |
|---|---|---|
| id | uuid PK | 套餐 ID |
| code | text UNIQUE | 稳定套餐代码 |
| name | text | 展示名称 |
| description | text | 套餐说明 |
| price_minor | bigint | 最小货币单位价格，例如分 |
| currency | char(3) | ISO 4217 货币代码 |
| duration_days | integer | 套餐有效天数 |
| is_active | boolean | 是否允许新购 |
| created_at / updated_at | timestamptz | 时间 |

### orders

| 字段 | 类型 | 说明 |
|---|---|---|
| id | uuid PK | 内部订单 ID |
| order_no | text UNIQUE | 面向用户的订单编号 |
| user_id | uuid FK | 所属用户 |
| plan_id | uuid FK | 所购套餐 |
| plan_name_snapshot | text | 下单时套餐名称快照 |
| amount_minor | bigint | 下单金额快照 |
| currency | char(3) | 货币代码 |
| status | text | pending / paid / cancelled / refunded / failed |
| created_at / updated_at | timestamptz | 时间 |

金额与套餐信息采用下单快照，避免日后修改套餐影响历史订单。状态变更必须由受信任的服务端完成，不能允许客户端自行把订单改为 paid。

### subscriptions

| 字段 | 类型 | 说明 |
|---|---|---|
| id | uuid PK | 订阅 ID |
| user_id | uuid FK | 所属用户 |
| order_id | uuid UNIQUE FK | 来源订单 |
| status | text | pending / active / expired / cancelled |
| starts_at | timestamptz | 生效时间 |
| ends_at | timestamptz | 到期时间 |
| created_at / updated_at | timestamptz | 时间 |

只有服务端确认订单满足生效条件后，才创建或激活订阅。取消、退款和到期规则需在正式上线前明确。

### admin_audit_logs

记录管理员 ID、操作对象、操作类型、时间和必要的变更摘要。禁止记录密码、访问令牌、银行卡完整信息或其他不必要的敏感数据。

## 4. 安全边界

1. 所有业务表启用 Supabase RLS。
2. 普通用户只能读取自己的订单和订阅；不能自行修改订单金额、支付状态、订阅状态或有效期。
3. 套餐目录仅向用户公开已启用的展示字段。
4. 管理员权限必须由服务端验证，不能仅依靠前端隐藏按钮。
5. Supabase service_role 密钥只能放在服务端密钥管理中，绝不能放入网页、APK、公开仓库或客户端配置。
6. 真实支付必须通过合规支付服务商的服务端回调验签后更新状态；本阶段不接入支付。
7. 记录最少必要的个人信息，并制定隐私告知、保存期限、删除与导出流程。

## 5. 建议状态流转

- 订单：pending → paid；pending → cancelled / failed；paid → refunded（退款须有服务端依据）。
- 订阅：pending → active → expired；active → cancelled（取消后是否立即失效，须由业务规则明确）。
- 客户端只展示状态，不拥有状态裁决权。

## 6. 下一阶段实施顺序

1. 核对 Supabase 当前 `profiles` 表字段和 RLS 策略。
2. 在测试环境创建 `plans`、`orders`、`subscriptions` 表及索引。
3. 为用户侧只读访问编写并测试 RLS。
4. 再设计服务端管理接口和管理员权限；之后才考虑支付沙箱。

## 7. 本稿尚未决定的业务规则

- 支持哪些币种与价格展示规则。
- 套餐按自然日还是精确时长计算。
- 退款后订阅如何处理。
- 管理员角色如何授予、撤销及审计。
- 是否允许续订、叠加时长或升级套餐。

以上规则确定前，不应将演示订单当作真实订单，也不应开放真实收款。
