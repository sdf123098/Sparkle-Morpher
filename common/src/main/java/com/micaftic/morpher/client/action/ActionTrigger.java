package com.micaftic.morpher.client.action;

import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionId;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Composable predicate tree for triggering semantic actions.
 *
 * <p>Hard contract (§2.4 / §9): scripts and Lua ({@link ScriptPredicate}) may ONLY trigger an
 * existing {@link ActionId} registered in {@link ActionCatalog}. They are never permitted to
 * invent new action IDs or request arbitrary clip names directly.</p>
 */
public sealed interface ActionTrigger permits
        ActionTrigger.AllOf,
        ActionTrigger.AnyOf,
        ActionTrigger.Not,
        ActionTrigger.MolangPredicate,
        ActionTrigger.ScriptPredicate,
        ActionTrigger.ContextPredicate {

    boolean matches(ActionContext context);

    static ActionTrigger always() {
        return ContextPredicate.ALWAYS;
    }

    static ActionTrigger never() {
        return ContextPredicate.NEVER;
    }

    static ActionTrigger allOf(ActionTrigger... triggers) {
        Objects.requireNonNull(triggers, "triggers");
        return new AllOf(List.of(triggers));
    }

    static ActionTrigger allOf(List<ActionTrigger> triggers) {
        return new AllOf(triggers);
    }

    static ActionTrigger anyOf(ActionTrigger... triggers) {
        Objects.requireNonNull(triggers, "triggers");
        return new AnyOf(List.of(triggers));
    }

    static ActionTrigger anyOf(List<ActionTrigger> triggers) {
        return new AnyOf(triggers);
    }

    static ActionTrigger not(ActionTrigger trigger) {
        return new Not(trigger);
    }

    static ActionTrigger molang(String expression) {
        return new MolangPredicate(expression);
    }

    static ActionTrigger script(String signalName, ActionId targetActionId) {
        return new ScriptPredicate(signalName, targetActionId, ActionCatalog.defaultCatalog());
    }

    static ActionTrigger script(String signalName, ActionId targetActionId, ActionCatalog catalog) {
        return new ScriptPredicate(signalName, targetActionId, catalog);
    }

    static ActionTrigger of(Predicate<ActionContext> predicate) {
        return new ContextPredicate(predicate);
    }

    record AllOf(List<ActionTrigger> triggers) implements ActionTrigger {
        public AllOf {
            Objects.requireNonNull(triggers, "triggers");
            triggers = List.copyOf(triggers);
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            for (ActionTrigger trigger : this.triggers) {
                if (!trigger.matches(context)) {
                    return false;
                }
            }
            return true;
        }
    }

    record AnyOf(List<ActionTrigger> triggers) implements ActionTrigger {
        public AnyOf {
            Objects.requireNonNull(triggers, "triggers");
            triggers = List.copyOf(triggers);
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            for (ActionTrigger trigger : this.triggers) {
                if (trigger.matches(context)) {
                    return true;
                }
            }
            return false;
        }
    }

    record Not(ActionTrigger child) implements ActionTrigger {
        public Not {
            Objects.requireNonNull(child, "child");
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            return !this.child.matches(context);
        }
    }

    record MolangPredicate(String expression) implements ActionTrigger {
        public MolangPredicate {
            if (expression == null || expression.isBlank()) {
                throw new IllegalArgumentException("Molang expression must be non-blank");
            }
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            return context.evaluateMolang(this.expression);
        }
    }

    /**
     * Script/Lua trigger predicate.
     *
     * <p>Enforces the action-engine boundary at construction time: {@code targetActionId} MUST exist
     * in {@link ActionCatalog}. Arbitrary clip names or unregistered IDs are rejected.</p>
     */
    record ScriptPredicate(String signalName, ActionId targetActionId) implements ActionTrigger {
        public ScriptPredicate {
            if (signalName == null || signalName.isBlank()) {
                throw new IllegalArgumentException("Script signal name must be non-blank");
            }
            Objects.requireNonNull(targetActionId, "targetActionId");
            if (!ActionCatalog.defaultCatalog().contains(targetActionId)) {
                throw new IllegalArgumentException(
                        "ScriptPredicate may only trigger registered catalog ActionId, rejected: " + targetActionId);
            }
        }

        public ScriptPredicate(String signalName, ActionId targetActionId, ActionCatalog catalog) {
            this(validateSignal(signalName), validateCatalogId(targetActionId, catalog));
        }

        private static String validateSignal(String signalName) {
            if (signalName == null || signalName.isBlank()) {
                throw new IllegalArgumentException("Script signal name must be non-blank");
            }
            return signalName;
        }

        private static ActionId validateCatalogId(ActionId id, ActionCatalog catalog) {
            Objects.requireNonNull(id, "targetActionId");
            Objects.requireNonNull(catalog, "catalog");
            if (!catalog.contains(id)) {
                throw new IllegalArgumentException(
                        "ScriptPredicate may only trigger registered catalog ActionId, rejected: " + id);
            }
            return id;
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            return context.evaluateScriptSignal(this.signalName);
        }
    }

    record ContextPredicate(Predicate<ActionContext> predicate) implements ActionTrigger {
        static final ContextPredicate ALWAYS = new ContextPredicate(ctx -> true);
        static final ContextPredicate NEVER = new ContextPredicate(ctx -> false);

        public ContextPredicate {
            Objects.requireNonNull(predicate, "predicate");
        }

        @Override
        public boolean matches(ActionContext context) {
            Objects.requireNonNull(context, "context");
            return this.predicate.test(context);
        }
    }
}
