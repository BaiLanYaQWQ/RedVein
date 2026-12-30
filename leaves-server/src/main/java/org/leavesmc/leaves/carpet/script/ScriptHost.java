// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

import org.leavesmc.leaves.carpet.script.exception.ExpressionException;
import org.leavesmc.leaves.carpet.script.exception.IntegrityException;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import org.leavesmc.leaves.carpet.script.value.FunctionValue;
import org.leavesmc.leaves.carpet.script.value.Value;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

public abstract class ScriptHost {
    private final Map<Long, Random> randomizers = new HashMap<>();

    public static final Logger LOG = LoggerFactory.getLogger("RedVein Scarpet");
    public final Map<Value, Value> systemGlobals = new HashMap<>();

    public boolean strict;
    public Expression.LoadOverride loadOverrides;
    public Expression.@Nullable ExpressionNode root;

    private final Set<String> deprecations = new HashSet<>();

    public Random getRandom(long aLong) {
        if (randomizers.size() > 65536) {
            randomizers.clear();
        }
        return randomizers.computeIfAbsent(aLong, seed -> new Random(seed));
    }

    public boolean resetRandom(long aLong) {
        return randomizers.remove(aLong) != null;
    }

    public static class ModuleData {
        Module parent;
        public final Map<String, FunctionValue> globalFunctions = new HashMap<>();
        public final Map<String, LazyValue> globalVariables = new HashMap<>();
        public final Map<String, ModuleData> functionImports = new HashMap<>(); // imported functions string to module
        public final Map<String, ModuleData> globalsImports = new HashMap<>(); // imported global variables string to module
        public final Map<String, ModuleData> futureImports = new HashMap<>(); // imports not known before used

        public ModuleData(Module parent) {
            this.parent = parent;
        }
    }

    private final Map<Module, ModuleData> moduleData = new HashMap<>(); // marking imports
    private final Map<String, Module> modules = new HashMap<>();

    public String getName() {
        return main == null ? null : main.name();
    }

    public String getVisualName() {
        return main == null ? "built-in default app" : main.name();
    }

    public boolean isDefaultApp() {
        return main == null;
    }

    public final @Nullable Module main;

    @FunctionalInterface
    public interface ErrorSnooper {
        List<String> apply(Expression expression, Token token, Context context, String message);
    }

    public ErrorSnooper errorSnooper = null;

    protected ScriptHost(@Nullable Module code) {
        this.main = code;
        this.loadOverrides = Expression.LoadOverride.DEFAULT;
        ModuleData moduleData = new ModuleData(code);
        initializeModuleGlobals(moduleData);
        this.moduleData.put(code, moduleData);
        this.modules.put(code == null ? null : code.name(), code);
    }

    void initializeModuleGlobals(ModuleData md) {
    }

    public void importModule(Context c, String moduleName) {
        if (modules.containsKey(moduleName.toLowerCase(Locale.ROOT))) {
            return;  // aready imported
        }
        if (modules.size() >= 32) throw new InternalExpressionException("Too many imported libraries");
        Module module = getModuleOrLibraryByName(moduleName);
        if (modules.containsKey(module.name())) {
            return;  // aready imported, once again, in case some discrepancies in names?
        }
        modules.put(module.name(), module);
        ModuleData data = new ModuleData(module);
        initializeModuleGlobals(data);
        moduleData.put(module, data);
        try {
            runModuleCode(c, module);
        } catch (RuntimeException | StackOverflowError failed) {
            moduleData.remove(module);
            modules.remove(module.name());
            throw failed;
        }
    }

    public void importNames(Context c, Module targetModule, String sourceModuleName, List<String> identifiers) {
        if (!moduleData.containsKey(targetModule)) {
            throw new InternalExpressionException("Cannot import to module that doesn't exist");
        }
        Module source = modules.get(sourceModuleName);
        ModuleData sourceData = moduleData.get(source);
        ModuleData targetData = moduleData.get(targetModule);
        if (sourceData == null || targetData == null) {
            throw new InternalExpressionException("Cannot import from module that is not imported");
        }
        for (String identifier : identifiers) {
            if (sourceData.globalFunctions.containsKey(identifier)) {
                targetData.functionImports.put(identifier, sourceData);
            } else if (sourceData.globalVariables.containsKey(identifier)) {
                targetData.globalsImports.put(identifier, sourceData);
            } else {
                targetData.futureImports.put(identifier, sourceData);
            }
        }
    }

    public Stream<String> availableImports(String moduleName) {
        Module source = modules.get(moduleName);
        ModuleData sourceData = moduleData.get(source);
        if (sourceData == null) {
            throw new InternalExpressionException("Cannot import from module that is not imported");
        }
        return Stream.concat(
                globalVariableNames(source, s -> s.startsWith("global_")),
                globalFunctionNames(source, s -> true)
        ).distinct().sorted();
    }

    protected abstract Module getModuleOrLibraryByName(String name);

    protected abstract void runModuleCode(Context c, Module module);

    public @Nullable FunctionValue getFunction(String name) {
        return getFunction(main, name);
    }

    public FunctionValue getAssertFunction(Module module, String name) {
        FunctionValue ret = getFunction(module, name);
        if (ret == null) {
            if (module == main) {
                throw new InternalExpressionException("Function '" + name + "' is not defined yet");
            } else {
                throw new InternalExpressionException("Function '" + name + "' is not defined nor visible by its name in the imported module '" + module.name() + "'");
            }
        }
        return ret;
    }

    private @Nullable FunctionValue getFunction(Module module, String name) {
        ModuleData local = getModuleData(module);
        FunctionValue ret = local.globalFunctions.get(name); // most uses would be from local scope anyways
        if (ret != null) {
            return ret;
        }
        ModuleData target = local.functionImports.get(name);
        if (target != null) {
            ret = target.globalFunctions.get(name);
            if (ret != null) {
                return ret;
            }
        }
        // not in local scope - will need to travel over import links
        target = local.futureImports.get(name);
        if (target == null) {
            return null;
        }
        target = findModuleDataFromFunctionImports(name, target, 0);
        if (target == null) {
            return null;
        }
        local.futureImports.remove(name);
        local.functionImports.put(name, target);
        return target.globalFunctions.get(name);
    }

    private @Nullable ModuleData findModuleDataFromFunctionImports(String name, ModuleData source, int ttl) {
        if (ttl > 64) {
            throw new InternalExpressionException("Cannot import " + name + ", either your imports are too deep or too loopy");
        }
        if (source.globalFunctions.containsKey(name)) {
            return source;
        }
        ModuleData imported = source.functionImports.get(name);
        if (imported != null) {
            return findModuleDataFromFunctionImports(name, imported, ttl + 1);
        }
        imported = source.futureImports.get(name);
        if (imported != null) {
            return findModuleDataFromFunctionImports(name, imported, ttl + 1);
        }
        return null;
    }

    public LazyValue getGlobalVariable(String name) {
        return getGlobalVariable(main, name);
    }

    public LazyValue getGlobalVariable(Module module, String name) {
        ModuleData local = getModuleData(module);
        LazyValue ret = local.globalVariables.get(name); // most uses would be from local scope anyways
        if (ret != null) {
            return ret;
        }
        ModuleData target = local.globalsImports.get(name);
        if (target != null) {
            ret = target.globalVariables.get(name);
            if (ret != null) {
                return ret;
            }
        }
        // not in local scope - will need to travel over import links
        target = local.futureImports.get(name);
        if (target == null) {
            return null;
        }
        target = findModuleDataFromGlobalImports(name, target, 0);
        if (target == null) {
            return null;
        }
        local.futureImports.remove(name);
        local.globalsImports.put(name, target);
        return target.globalVariables.get(name);
    }

    private ModuleData findModuleDataFromGlobalImports(String name, ModuleData source, int ttl) {
        if (ttl > 64) {
            throw new InternalExpressionException("Cannot import " + name + ", either your imports are too deep or too loopy");
        }
        if (source.globalVariables.containsKey(name)) {
            return source;
        }
        ModuleData imported = source.globalsImports.get(name);
        if (imported != null) {
            return findModuleDataFromGlobalImports(name, imported, ttl + 1);
        }
        imported = source.futureImports.get(name);
        if (imported != null) {
            return findModuleDataFromGlobalImports(name, imported, ttl + 1);
        }
        return null;
    }

    public void delFunctionWithPrefix(Module module, String prefix) {
        ModuleData data = getModuleData(module);
        data.globalFunctions.entrySet().removeIf(e -> e.getKey().startsWith(prefix));
        data.functionImports.entrySet().removeIf(e -> e.getKey().startsWith(prefix));
    }

    public void delFunction(Module module, String funName) {
        ModuleData data = getModuleData(module);
        data.globalFunctions.remove(funName);
        data.functionImports.remove(funName);
    }

    public void delGlobalVariableWithPrefix(Module module, String prefix) {
        ModuleData data = getModuleData(module);
        data.globalVariables.entrySet().removeIf(e -> e.getKey().startsWith(prefix));
        data.globalsImports.entrySet().removeIf(e -> e.getKey().startsWith(prefix));
    }

    public void delGlobalVariable(Module module, String varName) {
        ModuleData data = getModuleData(module);
        data.globalVariables.remove(varName);
        data.globalsImports.remove(varName);
    }

    private ModuleData getModuleData(Module module) {
        ModuleData data = moduleData.get(module);
        if (data == null) {
            throw new IntegrityException("Module structure changed for the app. Did you reload the app with tasks running?");
        }
        return data;
    }

    protected void assertAppIntegrity(Module module) {
        getModuleData(module);
    }

    public void addUserDefinedFunction(Context ctx, Module module, String name, FunctionValue fun) {
        getModuleData(module).globalFunctions.put(name, fun);
    }

    public void setGlobalVariable(Module module, String name, LazyValue lv) {
        getModuleData(module).globalVariables.put(name, lv);
    }

    public Stream<String> globalVariableNames(Module module, Predicate<String> predicate) {
        return Stream.concat(Stream.concat(
                getModuleData(module).globalVariables.keySet().stream(),
                getModuleData(module).globalsImports.keySet().stream()
        ), getModuleData(module).futureImports.keySet().stream().filter(s -> s.startsWith("global_"))).filter(predicate);
    }

    public Stream<String> globalFunctionNames(Module module, Predicate<String> predicate) {
        return Stream.concat(Stream.concat(
                getModuleData(module).globalFunctions.keySet().stream(),
                getModuleData(module).functionImports.keySet().stream()
        ), getModuleData(module).futureImports.keySet().stream().filter(s -> !s.startsWith("global_"))).filter(predicate);
    }

    public static final Logger DEPRECATION_LOG = LoggerFactory.getLogger("Scarpet Deprecation Warnings");

    public boolean issueDeprecation(String feature) {
        if (deprecations.contains(feature)) {
            return false;
        }
        deprecations.add(feature);
        DEPRECATION_LOG.warn("App '{}' uses '{}', which is deprecated for removal. Check the docs for a replacement", getVisualName(), feature);
        return true;
    }
}
