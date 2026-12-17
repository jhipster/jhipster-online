/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { Subject } from 'rxjs';

import { LoginService } from 'app/core/login/login.service';
import { AccountService } from 'app/core/auth/account.service';
import { AuthServerProvider } from 'app/core/auth/auth-jwt.service';

describe('LoginService', () => {
  it('clears the account when the sign-out starts, not when the sign-in page session has ended', () => {
    const signInPageSignOut = new Subject<void>();
    const authServerProvider = { logout: jest.fn(() => signInPageSignOut.asObservable()) } as unknown as AuthServerProvider;
    const accountService = { authenticate: jest.fn() } as unknown as AccountService;
    const service = new LoginService(accountService, authServerProvider);

    service.logout();

    expect(authServerProvider.logout).toHaveBeenCalled();
    expect(accountService.authenticate).toHaveBeenCalledWith(null);

    // A login made while the sign-in page session was still being ended is not cleared when that ends
    (accountService.authenticate as jest.Mock).mockClear();
    signInPageSignOut.complete();
    expect(accountService.authenticate).not.toHaveBeenCalled();
  });
});
