package io.github.rude56.poemstatus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

final class Reflect {
    private Reflect() {
    }
    static Class<?> findClass(String name, ClassLoader cl) {
        if (name == null) {
            return null;
        }
        try {
            if (cl != null) {
                return Class.forName(name, false, cl);
            }
        } catch (Throwable ignored) {

        }
        try {
            return Class.forName(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Method findMethod(Class<?> cls, String name, String... paramNames) {
        if (cls == null || name == null) {
            return null;
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (!name.equals(m.getName())) {
                continue;
            }
            if (paramNames == null) {
                if (m.getParameterCount() == 0) {
                    return m;
                }
                continue;
            }
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != paramNames.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < ps.length; i++) {
                if (paramNames[i] != null && !sameTypeName(ps[i], paramNames[i])) {
                    match = false;
                    break;
                }
            }
            if (match) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static boolean sameTypeName(Class<?> type, String wanted) {
        String actual = type.getName();
        if (actual.equals(wanted)) {
            return true;
        }

        if (wanted.endsWith("[]")) {
            String elem = wanted.substring(0, wanted.length() - 2);
            String descriptor = type.isArray() ? "[L" + elem + ";" : null;
            if (descriptor != null && descriptor.equals(actual)) {
                return true;
            }

            return type.isArray() && type.getComponentType() != null
                    && type.getComponentType().getName().equals(elem);
        }
        return false;
    }

    static Method findMethodLoose(Class<?> cls, String name, int paramCount, boolean firstIsArray) {
        if (cls == null || name == null) {
            return null;
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (!name.equals(m.getName()) || m.getParameterCount() != paramCount) {
                continue;
            }
            if (firstIsArray && paramCount > 0 && !m.getParameterTypes()[0].isArray()) {
                continue;
            }
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    // Resolve the common type once. OEM subclasses (including missing members) also get one lookup per type.
    static <T> Function<Object, T> byReceiver(Class<?> base, Function<Class<?>, T> find) {
        T common = find.apply(base);
        var others = new ConcurrentHashMap<Class<?>, Optional<T>>();
        Function<Class<?>, Optional<T>> lookup = type -> Optional.ofNullable(find.apply(type));
        return receiver -> receiver.getClass() == base ? common
                : others.computeIfAbsent(receiver.getClass(), lookup).orElse(null);
    }

    static Method noArgMethod(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Method method = c.getDeclaredMethod(name);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                // Try the superclass.
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // An OEM implementation may inherit the field.
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    static Object getField(Object target, String name) {
        if (target == null || name == null) return null;
        Field field = findField(target.getClass(), name);
        try {
            return field == null ? null : field.get(target);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }
}
