package ing.prometheusreengineer.minecraft.essential.verity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoverageTest {
    /** Surefire runs with jacoco-maven-plugin's agent, so this reaches it the way a game does. */
    @Test
    void writesTheAgentsDataWhenThereIsOne() {
        boolean agent;
        try {
            Class.forName("org.jacoco.agent.rt.RT", false, ClassLoader.getSystemClassLoader());
            agent = true;
        } catch (ClassNotFoundException e) {
            agent = false;
        }
        assertEquals(agent, Coverage.dump());
    }
}
