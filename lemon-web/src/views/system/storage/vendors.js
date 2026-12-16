import { StorageVendor } from '@/constants/enums'

/**
 * 常见对象存储服务商的预设：服务地址格式（{region} 替换为区域）、示例区域、访问风格建议值。
 * 都按 S3 兼容接口访问，选择服务商只用于带出这些值，保存后仍可修改
 */
export const VENDOR_PRESETS = {
  [StorageVendor.ALIYUN_OSS]: { endpoint: 'https://oss-{region}.aliyuncs.com', region: 'cn-hangzhou', pathStyle: false },
  [StorageVendor.TENCENT_COS]: { endpoint: 'https://cos.{region}.myqcloud.com', region: 'ap-guangzhou', pathStyle: false },
  [StorageVendor.HUAWEI_OBS]: { endpoint: 'https://obs.{region}.myhuaweicloud.com', region: 'cn-north-4', pathStyle: false },
  [StorageVendor.QINIU_KODO]: { endpoint: 'https://s3.{region}.qiniucs.com', region: 'cn-east-1', pathStyle: false },
  [StorageVendor.MINIO]: { endpoint: 'http://127.0.0.1:9000', region: '', pathStyle: true },
  [StorageVendor.AWS_S3]: { endpoint: 'https://s3.{region}.amazonaws.com', region: 'us-east-1', pathStyle: false },
  [StorageVendor.OTHER]: { endpoint: '', region: '', pathStyle: false }
}

/** 服务商在该区域的服务地址；没有预设格式时返回空 */
export function presetEndpoint(vendor, region) {
  const preset = VENDOR_PRESETS[vendor]
  if (!preset?.endpoint) return ''
  return preset.endpoint.replace('{region}', region || preset.region)
}
