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
import { ComponentFixture, TestBed, waitForAsync } from '@angular/core/testing';
import { BehaviorSubject } from 'rxjs';

import { AuthServerProvider } from 'app/core/auth/auth-jwt.service';
import { SignOutWarningComponent } from 'app/layouts/sign-out-warning/sign-out-warning.component';

describe('Component Tests', () => {
  describe('SignOutWarningComponent', () => {
    let fixture: ComponentFixture<SignOutWarningComponent>;
    const failed = new BehaviorSubject<boolean>(false);
    const authServerProvider = {
      signInPageSignOutFailed: () => failed.asObservable(),
      retrySignInPageSignOut: jest.fn(),
    };

    beforeEach(waitForAsync(() => {
      TestBed.configureTestingModule({
        declarations: [SignOutWarningComponent],
        providers: [{ provide: AuthServerProvider, useValue: authServerProvider }],
      }).compileComponents();
    }));

    beforeEach(() => {
      failed.next(false);
      fixture = TestBed.createComponent(SignOutWarningComponent);
    });

    it('should show nothing while the sign-in page is signed out', () => {
      fixture.detectChanges();

      expect(fixture.nativeElement.querySelector('.alert')).toBeNull();
    });

    it('should warn and offer to try again when the sign-in page could not be signed out', () => {
      failed.next(true);
      fixture.detectChanges();

      const alert: HTMLElement = fixture.nativeElement.querySelector('.alert');
      expect(alert.textContent).toContain('could not be signed out');
      alert.querySelector('button')!.click();
      expect(authServerProvider.retrySignInPageSignOut).toHaveBeenCalled();
    });
  });
});
