// Copyright 2026 Jabook Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.jabook.app.jabook.compose.data.remote.parser

import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.data.remote.RuTrackerError
import org.junit.Test

class ParsingValidatorsTest {
    private val guestHeader =
        """<html><body><a href="profile.php?mode=register">Регистрация</a>
        <form action="login.php"><input name="login_username"></form>"""

    @Test
    fun `a guest sees the topic although its header offers to sign in`() {
        val html = """$guestHeader<div class="post_body">Описание раздачи</div></body></html>"""
        assertThat(ParsingValidators.validateTopicDetails(html)).isNull()
    }

    @Test
    fun `the sign-in form in place of the topic is not a topic`() {
        val html = "$guestHeader<h1>Введите ваше имя и пароль</h1></body></html>"
        assertThat(ParsingValidators.validateTopicDetails(html)).isInstanceOf(RuTrackerError.Unauthorized::class.java)
    }
}
