/** 工作台入口（见 index.js）：设备与质量，权限与后端接口一致 */
export default [
  {
    // 我的任务：派给本人或本人班组的工序任务，扫流转卡或点任务直接报工
    key: 'mes-task',
    group: 'warehouse',
    title: 'mes.entry.task',
    color: '#eb2f96',
    url: '/pkg-mes/task/index',
    perm: 'mes:dispatch:mine',
    links: ['/mes/my-task']
  },
  {
    key: 'mes-equipment',
    group: 'quality',
    title: 'mes.entry.equipment',
    color: '#2f54eb',
    url: '/pkg-mes/equipment/index',
    perm: 'mes:equipment:list',
    links: ['/mes/equipment']
  },
  {
    // 设备点检：扫设备标签逐项填写，异常可直接报修
    key: 'mes-equipment-check',
    group: 'quality',
    title: 'mes.entry.check',
    color: '#13c2c2',
    url: '/pkg-mes/check/index',
    perm: 'mes:eqCheck:add',
    links: ['/mes/equipment-check']
  },
  {
    key: 'mes-maintenance',
    group: 'quality',
    title: 'mes.entry.maintenance',
    color: '#fa8c16',
    url: '/pkg-mes/maintenance/index',
    perm: 'mes:maintain:list',
    links: ['/mes/maintenance']
  },
  {
    key: 'mes-inspection',
    group: 'quality',
    title: 'mes.entry.inspection',
    color: '#52c41a',
    url: '/pkg-mes/inspection/index',
    perm: 'mes:qc:list',
    links: ['/qms/inspection']
  },
  {
    key: 'qms-ncr',
    group: 'quality',
    title: 'mes.entry.ncr',
    color: '#f5222d',
    url: '/pkg-mes/ncr/index',
    perm: 'qms:ncr:list',
    links: ['/qms/ncr']
  }
]
