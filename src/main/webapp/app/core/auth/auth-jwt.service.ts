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
import { Injectable } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { BehaviorSubject, Observable, defer, of } from 'rxjs';
import { catchError, map, retry } from 'rxjs/operators';
import { LocalStorageService, SessionStorageService } from 'ngx-webstorage';

import { Login } from 'app/core/login/login.model';
import { CSRFService } from './csrf.service';

/** Kept for the browser tab, so the warning stays after a reload until the sign-out succeeds. */
const SIGN_OUT_FAILED = 'mcpSignOutFailed';

type JwtToken = {
  id_token: string;
};

@Injectable({ providedIn: 'root' })
export class AuthServerProvider {
  private signOutFailed: BehaviorSubject<boolean>;

  constructor(
    private http: HttpClient,
    private $localStorage: LocalStorageService,
    private $sessionStorage: SessionStorageService,
    private csrfService: CSRFService,
  ) {
    this.signOutFailed = new BehaviorSubject<boolean>(this.$sessionStorage.retrieve(SIGN_OUT_FAILED) === true);
  }

  getToken(): string {
    return this.$localStorage.retrieve('authenticationToken') || this.$sessionStorage.retrieve('authenticationToken') || '';
  }

  login(credentials: Login): Observable<void> {
    return this.http
      .post<JwtToken>(SERVER_API_URL + 'api/authenticate', credentials)
      .pipe(map(response => this.authenticateSuccess(response, credentials.rememberMe)));
  }

  logout(): Observable<void> {
    return new Observable(observer => {
      this.$localStorage.clear('authenticationToken');
      this.$sessionStorage.clear('authenticationToken');
      // The assistant sign-in page keeps a session of its own: end it too, so the next person on this browser does not
      // approve an assistant as this user.
      const signOut = this.endSignInPageSession().subscribe(() => observer.complete());
      return () => signOut.unsubscribe();
    });
  }

  /** Tries again to end the session of the assistant sign-in page, after a sign-out that could not. */
  retrySignInPageSignOut(): void {
    this.endSignInPageSession().subscribe();
  }

  /** Whether the last sign-out could not end the session of the assistant sign-in page. */
  signInPageSignOutFailed(): Observable<boolean> {
    return this.signOutFailed.asObservable();
  }

  /**
   * Ends the session of the assistant sign-in page, retried once; a lasting failure is remembered and shown. It is sent
   * even without a CSRF cookie, since the cookie can be gone while the session is not: the server then refuses the request
   * and sets a new cookie, which the retry sends.
   */
  private endSignInPageSession(): Observable<void> {
    return defer(() => this.http.post<void>(SERVER_API_URL + 'login/sign-out', null, { headers: this.csrfHeaders() })).pipe(
      retry(1),
      map(() => this.setSignOutFailed(false)),
      catchError(() => {
        this.setSignOutFailed(true);
        return of(undefined);
      }),
    );
  }

  /** The CSRF token of the sign-in page, read from its cookie at each attempt. */
  private csrfHeaders(): HttpHeaders {
    const token = this.csrfService.getCSRF();
    return token ? new HttpHeaders({ 'X-XSRF-TOKEN': token }) : new HttpHeaders();
  }

  private setSignOutFailed(failed: boolean): void {
    if (failed) {
      this.$sessionStorage.store(SIGN_OUT_FAILED, true);
    } else {
      this.$sessionStorage.clear(SIGN_OUT_FAILED);
    }
    this.signOutFailed.next(failed);
  }

  private authenticateSuccess(response: JwtToken, rememberMe: boolean): void {
    const jwt = response.id_token;
    if (rememberMe) {
      this.$localStorage.store('authenticationToken', jwt);
      this.$sessionStorage.clear('authenticationToken');
    } else {
      this.$sessionStorage.store('authenticationToken', jwt);
      this.$localStorage.clear('authenticationToken');
    }
  }
}
