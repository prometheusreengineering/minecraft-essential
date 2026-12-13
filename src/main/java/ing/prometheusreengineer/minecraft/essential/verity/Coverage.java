package ing.prometheusreengineer.minecraft.essential.verity;

import ing.prometheusreengineer.verity.api.Verity;

/**
 * Writes the JaCoCo agent's data when CI started the game with it (.github/scripts/verity_profile.sh): Verity kills
 * the game once its checks finish, so the agent's own write on exit can't be counted on. Does nothing without the
 * agent. The agent is on the system class path, which the game's class loaders don't necessarily delegate to, and its
 * implementation classes aren't public, so it's reached through its public {@code IAgent} interface.
 */
final class Coverage {
    private Coverage() {}

    /** @return whether the agent's data was written */
    static boolean dump() {
        ClassLoader system = ClassLoader.getSystemClassLoader();
        try {
            Object agent = Class.forName("org.jacoco.agent.rt.RT", true, system).getMethod("getAgent").invoke(null);
            Class.forName("org.jacoco.agent.rt.IAgent", true, system).getMethod("dump", boolean.class).invoke(agent, false);
            return true;
        } catch (ClassNotFoundException e) {
            return false; // not a coverage run
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Verity.log("Could not write the coverage data: " + e);
            return false;
        }
    }
}
