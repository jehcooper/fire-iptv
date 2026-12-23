package app.sideline.tv.ui

import app.sideline.tv.data.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ViewingTest {
    private val data=Json.parseToJsonElement("""{"results":{
        "CA":{"flatrate":[{"provider_id":8,"provider_name":"Netflix"},{"provider_id":230,"provider_name":"Crave"}],
        "rent":[{"provider_id":8,"provider_name":"Netflix"}],"ads":[{"provider_id":5,"provider_name":"Free TV"}]},
        "US":{"flatrate":[{"provider_id":4,"provider_name":"Other"}]}}}""").jsonObject
    @Test fun subscriptionDoesNotIncludeRentals() {
        val v=Viewing(ids=setOf("8"))
        assertEquals(listOf("My subscription","With ads"),Listings.parse(data,v).map {it.kind})
        assertEquals(listOf("8","8"),Listings.parse(data,v.copy(free=false,paid=true)).map {it.service.id})
    }
    @Test fun noFallbackToAnotherCountry() {
        assertTrue(Listings.parse(data,Viewing("GB",onlyMine=false)).isEmpty())
        assertEquals("Other",Listings.parse(data,Viewing("US",onlyMine=false)).single().service.name)
    }
}
