package bd.shromikai.api.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ApiProperties.class)
class ApiConfiguration {

  @Bean
  ClientIpResolver clientIpResolver(ApiProperties properties) {
    return new ClientIpResolver(properties.clientIpHeader());
  }
}
