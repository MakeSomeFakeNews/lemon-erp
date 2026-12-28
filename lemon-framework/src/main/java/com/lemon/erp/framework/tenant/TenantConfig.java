package com.lemon.erp.framework.tenant;

import com.lemon.erp.framework.tenant.database.TenantDataSources;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@MapperScan(basePackageClasses = TenantDataSources.class, annotationClass = Mapper.class)
@EnableConfigurationProperties(TenantProperties.class)
public class TenantConfig {

    @Bean
    public TenantTaskDecorator tenantTaskDecorator() {
        return new TenantTaskDecorator();
    }
}
