package io.github.cnnceart.flymeears.host.hooks;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Reflection helpers for host classes. Every lookup stays inside the hooks layer. */
final class HostReflect {
    private HostReflect() { }

    static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue up the hierarchy.
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    static Object read(Object target, String name) throws Exception {
        return field(target.getClass(), name).get(target);
    }

    static Object readOptional(Object target, String name) {
        if (target == null) return null;
        try {
            return field(target.getClass(), name).get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void write(Object target, String name, Object value) throws Exception {
        field(target.getClass(), name).set(target, value);
    }

    static Method declaredMethod(Class<?> type, String name, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                // Continue up the hierarchy.
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    static Method methodByArity(Class<?> type, String name, int parameterCount)
            throws NoSuchMethodException {
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Method candidate : current.getDeclaredMethods()) {
                if (candidate.getName().equals(name)
                        && candidate.getParameterCount() == parameterCount) {
                    candidate.setAccessible(true);
                    return candidate;
                }
            }
        }
        for (Class<?> iface : type.getInterfaces()) {
            try {
                return methodByArity(iface, name, parameterCount);
            } catch (NoSuchMethodException ignored) {
                // Try the next interface.
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "/" + parameterCount);
    }

    static Object call(Object target, String name, Object... args) throws Exception {
        Method method = methodByArity(target.getClass(), name, args.length);
        return method.invoke(target, args);
    }

    static Constructor<?> constructor(Class<?> type, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Constructor<?> constructor = type.getDeclaredConstructor(parameterTypes);
        constructor.setAccessible(true);
        return constructor;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static Object enumConstant(Class<?> type, String name) {
        return Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), name);
    }
}
