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
import { Component } from '@angular/core';
import { Observable } from 'rxjs';

import { AuthServerProvider } from 'app/core/auth/auth-jwt.service';

/** Stays on every page while the assistant sign-in page may still be signed in on this browser. */
@Component({
  selector: 'jhi-sign-out-warning',
  template: `
    <div class="alert alert-warning" role="alert" *ngIf="failed | async">
      You are signed out of JHipster Online, but the AI assistant sign-in page could not be signed out on this browser. Someone else using
      this browser could approve an AI assistant with your account.
      <button type="button" class="btn btn-sm btn-warning ml-2" (click)="retry()">Try again</button>
    </div>
  `,
})
export class SignOutWarningComponent {
  readonly failed: Observable<boolean>;

  constructor(private authServerProvider: AuthServerProvider) {
    this.failed = authServerProvider.signInPageSignOutFailed();
  }

  retry(): void {
    this.authServerProvider.retrySignInPageSignOut();
  }
}
