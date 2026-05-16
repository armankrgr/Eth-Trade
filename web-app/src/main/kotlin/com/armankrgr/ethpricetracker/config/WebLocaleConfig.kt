package com.armankrgr.ethpricetracker.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.LocaleResolver
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor
import org.springframework.web.servlet.i18n.SessionLocaleResolver
import java.util.Locale

@Configuration
class WebLocaleConfig : WebMvcConfigurer {
    @Bean
    fun localeResolver(): LocaleResolver =
        SessionLocaleResolver().apply {
            setDefaultLocale(Locale.ENGLISH)
        }

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(
            LocaleChangeInterceptor().apply {
                paramName = "lang"
                setIgnoreInvalidLocale(true)
            },
        )
    }
}
