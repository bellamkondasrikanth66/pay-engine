package com.payengine.operator;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** Provides the operator that the guard has verified. Without one, the method cannot be called. */
class OperatorArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == Operator.class;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
            NativeWebRequest request, WebDataBinderFactory binderFactory) {
        Object operator = request.getAttribute(OperatorAccessGuard.OPERATOR_ATTRIBUTE,
                RequestAttributes.SCOPE_REQUEST);
        if (operator == null) {
            throw new IllegalStateException(parameter.getExecutable() + " is not marked as @OperatorOnly");
        }
        return operator;
    }
}
