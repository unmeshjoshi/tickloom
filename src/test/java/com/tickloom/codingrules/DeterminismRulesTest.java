package com.tickloom.codingrules;

import com.tickloom.future.TickCompletableFuture;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

//<codeFragment name="determinismRules">
@AnalyzeClasses(
        packages = {
                "com.tickloom.algorithms..",
                "com.tickloom.messaging..",
                "com.tickloom.wal..",
                "com.tickloom.future.."
        },
        importOptions = ImportOption.DoNotIncludeTests.class
)
class DeterminismRulesTest {

    @ArchTest
    static final ArchRule no_system_clock =
            noClasses().should().callMethod(System.class, "currentTimeMillis")
                    .orShould().callMethod(System.class, "nanoTime")
                    .orShould().dependOnClassesThat().belongToAnyOf(Instant.class, java.time.Clock.class)
                    .because("time must come from the simulated Clock or tick counter");

    @ArchTest
    static final ArchRule no_unseeded_randomness =
            noClasses().should().callMethod(Math.class, "random")
                    .orShould().callMethod(UUID.class, "randomUUID")
                    .orShould().callConstructor(Random.class)
                    .orShould().dependOnClassesThat().belongToAnyOf(ThreadLocalRandom.class, SecureRandom.class)
                    .because("all randomness must flow from the seeded RandomGenerator or IdGen");

    @ArchTest
    static final ArchRule no_threads_or_standard_futures =
            noClasses().that(not(equivalentTo(TickCompletableFuture.class)))
                    .should().dependOnClassesThat()
                    .belongToAnyOf(CompletableFuture.class, Executor.class, Executors.class, Thread.class)
                    .because("execution must stay on the single-threaded tick loop using TickCompletableFuture");

    @ArchTest
    static final ArchRule no_direct_network_or_disk_io =
            noClasses().should().dependOnClassesThat()
                    .resideInAnyPackage("java.net..", "java.nio.channels..", "java.nio.file..")
                    .because("all I/O must go through the Network and FileIO interfaces");

    @ArchTest
    static final ArchRule no_iteration_on_unordered_collections =
            classes().should(notIterateOverUnorderedCollections())
                    .because("iterating over unordered collections is nondeterministic; use LinkedHashMap or LinkedHashSet when iterating");

    private static ArchCondition<JavaClass> notIterateOverUnorderedCollections() {
        Set<Class<?>> unorderedMaps = Set.of(HashMap.class, ConcurrentHashMap.class, IdentityHashMap.class);
        Set<Class<?>> unorderedSets = Set.of(HashSet.class);
        Set<String> mapIterationMethods = Set.of("entrySet", "keySet", "values", "forEach");
        Set<String> setIterationMethods = Set.of("iterator", "forEach", "stream", "spliterator");

        return new ArchCondition<>("not iterate over unordered collections") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                boolean createsUnorderedMap = item.getConstructorCallsFromSelf().stream()
                        .anyMatch(c -> unorderedMaps.stream().anyMatch(t -> c.getTargetOwner().isEquivalentTo(t)));
                boolean createsUnorderedSet = item.getConstructorCallsFromSelf().stream()
                        .anyMatch(c -> unorderedSets.stream().anyMatch(t -> c.getTargetOwner().isEquivalentTo(t)));

                for (JavaCall<?> call : item.getMethodCallsFromSelf()) {
                    JavaClass owner = call.getTargetOwner();
                    if (createsUnorderedMap && owner.isAssignableTo(Map.class) && mapIterationMethods.contains(call.getName())) {
                        events.add(SimpleConditionEvent.violated(call,
                                item.getSimpleName() + " instantiates an unordered Map and iterates via " + call.getDescription()));
                    }
                    if (createsUnorderedSet && (owner.isAssignableTo(Set.class) || owner.isEquivalentTo(Iterable.class) || owner.isEquivalentTo(Collection.class))
                            && setIterationMethods.contains(call.getName())) {
                        events.add(SimpleConditionEvent.violated(call,
                                item.getSimpleName() + " instantiates an unordered Set and iterates via " + call.getDescription()));
                    }
                }
            }
        };
    }
}
//</codeFragment>

