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
import { HttpErrorResponse } from '@angular/common/http';
import { of, Subject, throwError } from 'rxjs';

import { JhonlineTestModule } from '../../../test.module';
import { AiAssistantsComponent } from 'app/account/ai-assistants/ai-assistants.component';
import { AiAssistantAuthorization, AiAssistantsService } from 'app/account/ai-assistants/ai-assistants.service';

describe('Component Tests', () => {
  describe('AiAssistantsComponent', () => {
    let comp: AiAssistantsComponent;
    let fixture: ComponentFixture<AiAssistantsComponent>;
    let service: AiAssistantsService;

    const claude: AiAssistantAuthorization = {
      id: 'a1',
      clientId: 'https://claude.ai/oauth/mcp-oauth-client-metadata',
      clientName: 'Claude',
      scopes: ['jdl:read', 'unknown:scope'],
      lastUsed: '2026-12-06T10:00:00Z',
    };
    const other: AiAssistantAuthorization = { id: 'a2', clientId: 'cli-client', clientName: null, scopes: [], lastUsed: null };

    beforeEach(waitForAsync(() => {
      TestBed.configureTestingModule({
        imports: [JhonlineTestModule],
        declarations: [AiAssistantsComponent],
      })
        .overrideTemplate(AiAssistantsComponent, '')
        .compileComponents();
    }));

    beforeEach(() => {
      fixture = TestBed.createComponent(AiAssistantsComponent);
      comp = fixture.componentInstance;
      service = fixture.debugElement.injector.get(AiAssistantsService);
    });

    it('loads the authorizations', () => {
      spyOn(service, 'query').and.returnValue(of([claude, other]));
      comp.ngOnInit();
      expect(comp.loading).toBe(false);
      expect(comp.authorizations.length).toBe(2);
      expect(comp.name(claude)).toBe('Claude');
      expect(comp.name(other)).toBe('cli-client');
      expect(comp.scopeLabel('jdl:read')).toContain('Read your saved JDL models');
      expect(comp.scopeLabel('unknown:scope')).toBe('unknown:scope');
    });

    it('shows an error when loading fails', () => {
      spyOn(service, 'query').and.returnValue(throwError(() => new Error('boom')));
      comp.ngOnInit();
      expect(comp.error).toBe(true);
      expect(comp.loading).toBe(false);
    });

    it('revokes after confirmation and removes the row', () => {
      spyOn(service, 'query').and.returnValue(of([claude, other]));
      spyOn(service, 'revoke').and.returnValue(of({}));
      comp.ngOnInit();
      comp.askRevoke(claude);
      expect(comp.confirming).toBe('a1');
      comp.revoke(claude);
      expect(service.revoke).toHaveBeenCalledWith('a1');
      expect(comp.authorizations).toEqual([other]);
      expect(comp.revoked).toBe('Claude');
      expect(comp.confirming).toBeNull();
    });

    it('keeps the row when revoking fails', () => {
      spyOn(service, 'query').and.returnValue(of([claude]));
      spyOn(service, 'revoke').and.returnValue(throwError(() => new Error('boom')));
      comp.ngOnInit();
      comp.revoke(claude);
      expect(comp.authorizations).toEqual([claude]);
      expect(comp.error).toBe(true);
    });

    it('treats an assistant already revoked elsewhere as removed', () => {
      spyOn(service, 'query').and.returnValue(of([claude, other]));
      spyOn(service, 'revoke').and.returnValue(throwError(new HttpErrorResponse({ status: 404 })));
      comp.ngOnInit();
      comp.revoke(claude);
      expect(comp.authorizations).toEqual([other]);
      expect(comp.revoked).toBe('Claude');
      expect(comp.error).toBe(false);
    });

    it('clears the error once a retried revocation succeeds', () => {
      spyOn(service, 'query').and.returnValue(of([claude]));
      const revoke = spyOn(service, 'revoke').and.returnValue(throwError(new HttpErrorResponse({ status: 500 })));
      comp.ngOnInit();
      comp.revoke(claude);
      expect(comp.error).toBe(true);
      revoke.and.returnValue(of({}));
      comp.revoke(claude);
      expect(comp.error).toBe(false);
      expect(comp.authorizations).toEqual([]);
    });

    it('sends one request when the confirmation is clicked twice', () => {
      spyOn(service, 'query').and.returnValue(of([claude]));
      const pending = new Subject<{}>();
      spyOn(service, 'revoke').and.returnValue(pending);
      comp.ngOnInit();
      comp.revoke(claude);
      comp.revoke(claude);
      expect(service.revoke).toHaveBeenCalledTimes(1);
      expect(comp.revoking).toBe('a1');
      pending.next({});
      pending.complete();
      expect(comp.revoking).toBeNull();
      expect(comp.authorizations).toEqual([]);
    });
  });
});
