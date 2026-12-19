package dev.ujhhgtg.wekit.features.items.contacts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SecretEntrySessionTest {
    @Test fun acceptsOnlyFreshOutgoingSelfText() {
        val gate=SecretEntrySession()
        assertFalse(gate.reveal(true,"me","other",true,1,"无语0417",1000,900,1000))
        assertFalse(gate.reveal(true,"me","me",false,1,"无语0417",1000,900,1000))
        assertFalse(gate.reveal(true,"me","me",true,3,"无语0417",1000,900,1000))
        assertFalse(gate.reveal(true,"me","me",true,1,"无语0417 ",1000,900,1000))
        assertFalse(gate.reveal(true,"me","me",true,1,"无语0417",800,900,1000))
        assertTrue(gate.reveal(true,"me","me",true,1,"无语0417",1000,900,1000))
        assertTrue(gate.visible(true,"me",1001))
        assertFalse(gate.visible(true,"other",1001))
    }
    @Test fun closeRehidesEntryAndReplayDoesNotReopenIt() {
        val gate=SecretEntrySession()
        assertTrue(gate.reveal(true,"me","me",true,1,"无语0417",1000,900,1000))
        gate.close()
        assertFalse(gate.visible(true,"me",1001))
        assertFalse(gate.reveal(true,"me","me",true,1,"无语0417",1000,900,1001))
        assertTrue(gate.reveal(true,"me","me",true,1,"无语0417",2000,900,2000))
    }
    @Test fun disabledFeatureStaysConfigurableAndExpiredSessionHides() {
        val gate=SecretEntrySession()
        assertTrue(gate.visible(false,"",0));assertFalse(gate.visible(true,"me",0))
        gate.reveal(true,"me","me",true,1,"无语0417",1000,900,1000)
        assertFalse(gate.visible(true,"me",601000))
        assertFalse(gate.visible(true,"me",-1000))
    }
    @Test fun remoteOldFutureAndDisabledCommandsNeverReveal() {
        val gate=SecretEntrySession()
        assertFalse(gate.reveal(false,"me","me",true,1,"无语0417",1000,900,1000))
        assertFalse(gate.reveal(true,"me","me",true,1,"无语0417",1000,900,62000))
        assertFalse(gate.reveal(true,"me","me",true,1,"无语0417",10000,900,1000))
    }
}
