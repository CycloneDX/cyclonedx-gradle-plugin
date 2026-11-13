/*
 * This file is part of CycloneDX Gradle Plugin.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: Apache-2.0
 * Copyright (c) OWASP Foundation. All Rights Reserved.
 */
package org.cyclonedx.gradle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.cyclonedx.model.OrganizationalContact;
import org.cyclonedx.model.OrganizationalEntity;
import org.cyclonedx.model.organization.PostalAddress;
import org.junit.jupiter.api.Test;

/**
 * The main component names the organizational entity without the bom-refs that {@code metadata.manufacturer} keeps. The
 * copy is written field by field, so a field cyclonedx-core-java adds to one of the copied types fails
 * {@link #theCopiedTypesHaveNoFieldTheCopyMisses()} until the copy carries it.
 */
class SbomBuilderManufacturerCopyTest {

    @Test
    void copiesEverythingButTheBomRefs() {
        final PostalAddress address = new PostalAddress();
        address.setBomRef("acme-address");
        address.setCountry("DE");
        address.setRegion("Bavaria");
        address.setLocality("Landshut");
        address.setPostOfficeBoxNumber("42");
        address.setPostalCode("84028");
        address.setStreetAddress("Example Street 1");
        final OrganizationalContact contact = new OrganizationalContact();
        contact.setBomRef("acme-contact");
        contact.setName("Jane Doe");
        contact.setEmail("jane@example.com");
        contact.setPhone("+49 0000 000000");
        final OrganizationalEntity entity = new OrganizationalEntity();
        entity.setBomRef("acme");
        entity.setName("ACME");
        entity.setUrls(new ArrayList<>(Collections.singletonList("https://acme.example")));
        entity.setAddress(address);
        entity.setContacts(new ArrayList<>(Collections.singletonList(contact)));

        final OrganizationalEntity copy = SbomBuilder.withoutBomRefs(entity);

        assertNull(copy.getBomRef());
        assertEquals("ACME", copy.getName());
        assertEquals(Collections.singletonList("https://acme.example"), copy.getUrls());
        assertNotSame(entity.getUrls(), copy.getUrls());
        final PostalAddress addressCopy = copy.getAddress();
        assertNull(addressCopy.getBomRef());
        assertEquals("DE", addressCopy.getCountry());
        assertEquals("Bavaria", addressCopy.getRegion());
        assertEquals("Landshut", addressCopy.getLocality());
        assertEquals("42", addressCopy.getPostOfficeBoxNumber());
        assertEquals("84028", addressCopy.getPostalCode());
        assertEquals("Example Street 1", addressCopy.getStreetAddress());
        assertEquals(1, copy.getContacts().size());
        final OrganizationalContact contactCopy = copy.getContacts().get(0);
        assertNull(contactCopy.getBomRef());
        assertEquals("Jane Doe", contactCopy.getName());
        assertEquals("jane@example.com", contactCopy.getEmail());
        assertEquals("+49 0000 000000", contactCopy.getPhone());

        assertEquals("acme", entity.getBomRef());
        assertEquals("acme-address", address.getBomRef());
        assertEquals("acme-contact", contact.getBomRef());
    }

    @Test
    void copiesAnEntityWithNameOnly() {
        final OrganizationalEntity entity = new OrganizationalEntity();
        entity.setName("ACME");

        final OrganizationalEntity copy = SbomBuilder.withoutBomRefs(entity);

        assertEquals("ACME", copy.getName());
        assertNull(copy.getUrls());
        assertNull(copy.getAddress());
        assertNull(copy.getContacts());
    }

    @Test
    void theCopiedTypesHaveNoFieldTheCopyMisses() {
        assertEquals(
                names("bomRef", "name", "url", "address", "contact"), instanceFieldsOf(OrganizationalEntity.class));
        assertEquals(
                names("bomRef", "country", "region", "locality", "postOfficeBoxNumber", "postalCode", "streetAddress"),
                instanceFieldsOf(PostalAddress.class));
        assertEquals(names("bomRef", "name", "email", "phone"), instanceFieldsOf(OrganizationalContact.class));
    }

    private static Set<String> names(final String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    private static Set<String> instanceFieldsOf(final Class<?> type) {
        final Set<String> fields = new HashSet<>();
        for (Class<?> current = type; current != Object.class; current = current.getSuperclass()) {
            for (final Field field : current.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
                    fields.add(field.getName());
                }
            }
        }
        return fields;
    }
}
