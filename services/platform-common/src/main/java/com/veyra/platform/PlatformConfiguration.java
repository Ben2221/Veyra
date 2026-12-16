package com.veyra.platform;

import com.veyra.platform.security.ApiSecurity;
import com.veyra.platform.web.ApiExceptionHandler;
import com.veyra.platform.web.CorrelationIdFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Imported by every servlet service for uniform errors, correlation IDs and token checks. */
@Configuration(proxyBeanMethods = false)
@Import({ApiExceptionHandler.class, CorrelationIdFilter.class, ApiSecurity.class})
public class PlatformConfiguration {
}
