package com.payengine.operator;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

/**
 * Marks a controller, or one of its methods, that only a verified operator may call. Methods
 * learn who that is from an {@link Operator} parameter.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface OperatorOnly {

    final class Methods {

        private Methods() {
        }

        public static boolean isOperatorOnly(HandlerMethod method) {
            return method.hasMethodAnnotation(OperatorOnly.class)
                    || AnnotatedElementUtils.hasAnnotation(method.getBeanType(), OperatorOnly.class);
        }
    }
}
