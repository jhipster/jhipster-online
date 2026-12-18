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
import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { LocalStorageService, SessionStorageService } from 'ngx-webstorage';

import { AuthServerProvider } from 'app/core/auth/auth-jwt.service';
import { CSRFService } from 'app/core/auth/csrf.service';

describe('Service Tests', () => {
  describe('AuthServerProvider', () => {
    let service: AuthServerProvider;
    let httpMock: HttpTestingController;
    let csrf: string;
    const localStorage = { clear: jest.fn(), retrieve: jest.fn(), store: jest.fn() };
    const sessionStorage = { clear: jest.fn(), retrieve: jest.fn(), store: jest.fn() };

    beforeEach(() => {
      csrf = '';
      TestBed.configureTestingModule({
        imports: [HttpClientTestingModule],
        providers: [
          { provide: LocalStorageService, useValue: localStorage },
          { provide: SessionStorageService, useValue: sessionStorage },
          { provide: CSRFService, useValue: { getCSRF: () => csrf } },
        ],
      });
      service = TestBed.inject(AuthServerProvider);
      httpMock = TestBed.inject(HttpTestingController);
      localStorage.clear.mockClear();
      sessionStorage.clear.mockClear();
      sessionStorage.store.mockClear();
    });

    afterEach(() => {
      httpMock.verify();
    });

    it('should end the session of the sign-in page even when its CSRF cookie is missing', () => {
      let completed = false;
      let failed: boolean | undefined;
      service.signInPageSignOutFailed().subscribe(value => (failed = value));
      service.logout().subscribe({ complete: () => (completed = true) });

      // Refused without a token, and the refusal sets a new cookie that the retry sends
      const refused = httpMock.expectOne({ method: 'POST', url: SERVER_API_URL + 'login/sign-out' });
      expect(refused.request.headers.has('X-XSRF-TOKEN')).toBe(false);
      csrf = 'new-token';
      refused.flush(null, { status: 403, statusText: 'Forbidden' });
      const retried = httpMock.expectOne({ method: 'POST', url: SERVER_API_URL + 'login/sign-out' });
      expect(retried.request.headers.get('X-XSRF-TOKEN')).toBe('new-token');
      retried.flush(null, { status: 204, statusText: 'No Content' });
      expect(completed).toBe(true);
      expect(failed).toBe(false);
      expect(localStorage.clear).toHaveBeenCalledWith('authenticationToken');
      expect(sessionStorage.clear).toHaveBeenCalledWith('authenticationToken');
    });

    it('should end the session of the assistant sign-in page', () => {
      csrf = 'token';
      let completed = false;
      service.logout().subscribe({ complete: () => (completed = true) });

      const req = httpMock.expectOne({ method: 'POST', url: SERVER_API_URL + 'login/sign-out' });
      expect(completed).toBe(false);
      req.flush(null, { status: 204, statusText: 'No Content' });
      expect(completed).toBe(true);
      expect(localStorage.clear).toHaveBeenCalledWith('authenticationToken');
    });

    it('should sign out of the website and show a lasting warning when the session could not be ended', () => {
      csrf = 'token';
      let completed = false;
      let failed: boolean | undefined;
      service.signInPageSignOutFailed().subscribe(value => (failed = value));
      service.logout().subscribe({ complete: () => (completed = true) });

      httpMock.expectOne(SERVER_API_URL + 'login/sign-out').flush(null, { status: 500, statusText: 'Server Error' });
      expect(completed).toBe(false);
      // Retried once before the failure is shown
      httpMock.expectOne(SERVER_API_URL + 'login/sign-out').flush(null, { status: 500, statusText: 'Server Error' });
      expect(completed).toBe(true);
      expect(localStorage.clear).toHaveBeenCalledWith('authenticationToken');
      expect(failed).toBe(true);
      expect(sessionStorage.store).toHaveBeenCalledWith('mcpSignOutFailed', true);

      // Trying again from the warning ends the session and removes the warning
      service.retrySignInPageSignOut();
      httpMock.expectOne(SERVER_API_URL + 'login/sign-out').flush(null, { status: 204, statusText: 'No Content' });
      expect(failed).toBe(false);
      expect(sessionStorage.clear).toHaveBeenCalledWith('mcpSignOutFailed');
    });

    it('should send the new CSRF cookie when trying again after a failed sign-out whose cookie is gone', () => {
      csrf = 'token';
      let failed: boolean | undefined;
      service.signInPageSignOutFailed().subscribe(value => (failed = value));
      service.logout().subscribe();
      httpMock.expectOne(SERVER_API_URL + 'login/sign-out').flush(null, { status: 500, statusText: 'Server Error' });
      httpMock.expectOne(SERVER_API_URL + 'login/sign-out').flush(null, { status: 500, statusText: 'Server Error' });
      expect(failed).toBe(true);
      csrf = '';

      service.retrySignInPageSignOut();
      const refused = httpMock.expectOne(SERVER_API_URL + 'login/sign-out');
      csrf = 'new-token';
      refused.flush(null, { status: 403, statusText: 'Forbidden' });
      expect(failed).toBe(true);
      const retried = httpMock.expectOne(SERVER_API_URL + 'login/sign-out');
      expect(retried.request.headers.get('X-XSRF-TOKEN')).toBe('new-token');
      retried.flush(null, { status: 204, statusText: 'No Content' });
      expect(failed).toBe(false);
    });
  });
});
